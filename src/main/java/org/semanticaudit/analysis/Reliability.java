package org.semanticaudit.analysis;

import java.util.*;
import java.util.stream.Collectors;
import org.semanticaudit.analysis.BusinessProtocol.*;
import org.semanticaudit.ir.Facts;
import org.semanticaudit.ir.Facts.*;
import org.semanticaudit.semantic.*;
import org.semanticaudit.verification.ProtocolVerifier;
import org.semanticaudit.verification.ProtocolVerifier.*;

// Controlled integer counters. Only positive writes generate benchmark obligations.
public final class Reliability {
    private Reliability() {}
    public record Frozen(int version, int ir, String jdk, String train, SortedMap<String,String> sources,
                         Model model, SortedMap<String,SortedSet<String>> terms, SortedSet<String> sameField) {}
    public record Action(long offset, long line, String target, String field, int direction,
                         int slot, String role, double similarity, String agreement, List<String> chain) {}
    public record Decision(long offset, String policy, String status, String reason, Proof proof) {}
    public record Composite(String file, String caller, List<Action> actions, String group,
                            List<Decision> obligations, String status) {}
    public record Report(int version, String modelHash, String train, String test, List<Composite> methods) {}
    private enum GroupMode { RAW, BOUND, CONSENSUS, STRICT }

    private static Map<String,String> fields(List<Unit> units, Corpus corpus) {
        var result = new HashMap<String,String>();
        for (var u : units) for (var m : u.methods())
            if (m.mutation() != null) result.put(m.id(), m.mutation().fieldId());
        for (var op : corpus.operations().values())
            if (!op.chain().isEmpty()) result.put(op.id(), result.get(op.chain().getLast()));
        return result;
    }

    public static Frozen fit(String snapshot, List<Unit> units) {
        var engine = new BusinessProtocol(units, new FieldEmbedding(), true);
        var model = engine.fit(Group.ENHANCED);
        var fields = fields(units, engine.corpus());
        var terms = new TreeMap<String,SortedSet<String>>();
        var clusters = model.associations().roles().clusters();
        clusters.forEach((key, members) -> {
            var names = members.stream().map(fields::get).map(id -> id.substring(id.lastIndexOf('#')+1)).toList();
            terms.put(key, FieldEmbedding.terms(names));
        });
        var same = new TreeSet<String>();
        for (var rule : model.rules()) if (rule.accepted()) {
            var declarations = new HashSet<String>();
            for (var key : List.of(rule.trigger(),rule.partner()))
                clusters.get(key).forEach(id -> declarations.add(fields.get(id)));
            if (declarations.size() == 1 && !declarations.contains(null)) same.add(rule.trigger());
        }
        return new Frozen(1,Facts.VERSION,Runtime.version().toString(),snapshot,
                engine.corpus().sources(),model,terms,same);
    }

    private static String agreement(Frozen frozen, RolePrediction prediction) {
        if (prediction.cluster() == null) return prediction.reason();
        var words = FieldEmbedding.terms(List.of(prediction.input().field()));
        var directions = frozen.model().associations().roles().directions();
        var votes = frozen.terms().entrySet().stream()
                .filter(e -> directions.get(e.getKey()) == prediction.delta())
                .filter(e -> !Collections.disjoint(e.getValue(),words)).map(Map.Entry::getKey).toList();
        if (votes.isEmpty()) return "no_anchor";
        if (votes.size() > 1) return "ambiguous_anchor";
        return votes.getFirst().equals(prediction.cluster()) ? "agree" : "conflict";
    }

    public static Report evaluate(Frozen frozen, String digest, String snapshot, List<Unit> units) {
        if (frozen.version() != 1 || frozen.ir() != Facts.VERSION || !Runtime.version().toString().equals(frozen.jdk()))
            throw new IllegalArgumentException("Incompatible reliability model");
        var engine = new BusinessProtocol(units, new FieldEmbedding(), true);
        var corpus = engine.corpus();
        if (!Collections.disjoint(frozen.sources().values(), corpus.sources().values()))
            throw new IllegalArgumentException("Repeated training source");
        var fields = fields(units, corpus);
        var roles = engine.predictRoles(frozen.model()).stream().collect(Collectors.toMap(RolePrediction::id,p -> p));
        var results = new ArrayList<Composite>();
        for (var unit : units) {
            var calls = unit.calls().stream().collect(Collectors.groupingBy(Call::caller));
            for (var m : unit.methods()) {
                if (corpus.operations().containsKey(m.id()) || m.flow() == null) continue;
                var actions = new ArrayList<Action>();
                for (var c : calls.getOrDefault(m.id(),List.of())) {
                    if (c.target() == null || !roles.containsKey(c.target())) continue;
                    var p = roles.get(c.target());
                    var op = corpus.operations().get(c.target());
                    actions.add(new Action(c.span().start(),c.span().line(),op.id(),fields.get(op.id()),
                            p.delta(),op.slot(),p.cluster(),p.score(),agreement(frozen,p),op.chain()));
                }
                if (actions.stream().noneMatch(a -> a.direction() > 0)) continue;
                for (var mode : GroupMode.values()) {
                    var obligations = new ArrayList<Decision>();
                    for (var a : actions) if (a.direction() > 0)
                        obligations.add(decide(frozen,mode,m,actions,a));
                    String status = obligations.stream().anyMatch(d -> d.status().equals("witnessed_deviation"))
                            ? "witnessed_deviation" : obligations.stream().allMatch(d -> d.status().equals("satisfied"))
                            ? "satisfied" : "unknown";
                    results.add(new Composite(unit.path(),m.id(),List.copyOf(actions),mode.name(),
                            List.copyOf(obligations),status));
                }
            }
        }
        return new Report(1,digest,frozen.train(),snapshot,List.copyOf(results));
    }

    private static Decision decide(Frozen frozen, GroupMode mode, Method method, List<Action> actions, Action focus) {
        var rules = frozen.model().rules().stream().filter(r -> r.accepted() && r.trigger().equals(focus.role())).toList();
        if (focus.role() == null || rules.size() != 1)
            return new Decision(focus.offset(),null,"abstained",focus.role() == null ? focus.agreement() : "non_unique_rule",null);
        var rule = rules.getFirst();
        String policy = rule.policy().name();
        boolean bind = mode != GroupMode.RAW;
        if (bind && !frozen.sameField().contains(focus.role()))
            return new Decision(focus.offset(),policy,"abstained","unproven_field_relation",null);
        if (mode == GroupMode.CONSENSUS || mode == GroupMode.STRICT) {
            if (!focus.agreement().equals("agree") && (mode == GroupMode.STRICT || !focus.agreement().equals("no_anchor")))
                return new Decision(focus.offset(),policy,"abstained",focus.agreement(),null);
        }
        var events = new ArrayList<Event>();
        for (var a : actions) {
            boolean foreign = bind && !focus.field().equals(a.field());
            boolean trigger = !foreign && rule.trigger().equals(a.role());
            String reason = null;
            if (foreign) reason = "independent_write";
            else if (a.role() == null) reason = "unassigned_write";
            else if (!trigger && !rule.partner().equals(a.role()))
                reason = bind ? "incompatible_field_role" : "independent_write";
            events.add(new Event(a.offset(),trigger,a.slot(),reason,a.chain()));
        }
        var proofs = new ProtocolVerifier().check(new Job(method.flow(),method.parameters(),events,4096),rule.policy());
        var proof = proofs.stream().filter(p -> p.offset() == focus.offset()).findFirst().orElseThrow();
        return new Decision(focus.offset(),policy,proof.status(),proof.gaps().isEmpty() ? null :
                String.join(",",proof.gaps()),proof);
    }
}
