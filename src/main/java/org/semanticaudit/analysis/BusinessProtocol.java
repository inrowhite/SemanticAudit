package org.semanticaudit.analysis;

import java.util.*;
import java.util.stream.Collectors;
import org.semanticaudit.ir.Facts.*;
import org.semanticaudit.mining.Associations;
import org.semanticaudit.semantic.Corpus;
import org.semanticaudit.semantic.Corpus.*;
import org.semanticaudit.semantic.Features.Mode;
import org.semanticaudit.semantic.FieldEmbedding;
import org.semanticaudit.semantic.LocalEmbedding;
import org.semanticaudit.cluster.RoleModel;
import org.semanticaudit.verification.ProtocolVerifier;
import org.semanticaudit.verification.ProtocolVerifier.*;

// Only one-step mutations are eligible. No field, operation pair or direction is predefined.
public final class BusinessProtocol {
    public enum Group { NAME, EXACT, VECTOR, READ_KEY, NO_READ, NO_DIRECTION, ENHANCED;
        boolean usesEmbedding() { return this == NO_READ || this == NO_DIRECTION || this == ENHANCED; }
    }
    public record Rule(String trigger, String partner, Policy policy, int eligible, List<String> support,
                       List<String> violations, List<String> unknown, double confidence, boolean accepted) {}
    public record Model(Group group, String encoder, Associations associations, List<Rule> rules) {}
    public record RolePrediction(Group group, String id, LocalEmbedding.Input input, int delta,
                                 String cluster, double score, String reason) {}
    public record Finding(String group, String file, long line, String caller, String target,
                          String effect, long frequency, String role, double similarity, String status,
                          String reason, Rule rule, Proof proof) {}
    private record Caller(String file, Method method, List<Call> calls) {}
    private record Label(String id, double score, String reason) {}

    private final Corpus corpus;
    private final LocalEmbedding encoder;
    private final Map<String, LocalEmbedding.Input> inputs;
    private final Map<LocalEmbedding.Input, SortedMap<String,Double>> vectorCache = new HashMap<>();
    private final SortedMap<String, Integer> directions = new TreeMap<>();
    private final List<Caller> callers = new ArrayList<>();
    private final ProtocolVerifier verifier = new ProtocolVerifier();

    public BusinessProtocol(List<Unit> units) {
        this(units, new FieldEmbedding());
    }

    public BusinessProtocol(List<Unit> units, LocalEmbedding encoder) {
        this(units, encoder, false);
    }

    public Corpus corpus() { return corpus; }

    public BusinessProtocol(List<Unit> units, LocalEmbedding encoder, boolean summarize) {
        this.encoder = Objects.requireNonNull(encoder);
        inputs = LocalEmbedding.inputs(units);
        var ops = new TreeMap<String,Operation>();
        var sources = new TreeMap<String,String>();
        for (var u : units) {
            if (!u.problems().isEmpty()) throw new IllegalArgumentException("Incomplete business input: " + u.path());
            sources.put(u.path(), u.sha256());
            for (var m : u.methods()) {
                var w = m.mutation();
                if (w != null) {
                    ops.put(m.id(), new Operation(m.id(), m.name(), w.slot(), w.field() + "/" + w.delta()));
                    directions.put(m.id(), w.delta());
                }
            }
        }
        if (summarize) {
            Corpus.composeWrites(units, ops);
            for (var op : ops.values()) {
                if (op.chain().isEmpty()) continue;
                String leaf = op.chain().getLast();
                var source = inputs.get(leaf);
                directions.put(op.id(), directions.get(leaf));
                inputs.put(op.id(), new LocalEmbedding.Input(op.name(), source.field(), source.type(),
                        op.slot(), source.readers()));
            }
        }
        var exclusions = new TreeMap<String,String>();
        var sites = new ArrayList<Site>();
        for (var u : units) {
            var byCaller = u.calls().stream().collect(Collectors.groupingBy(Call::caller));
            for (var m : u.methods()) {
                if (summarize && ops.containsKey(m.id())) continue;
                var calls = byCaller.getOrDefault(m.id(), List.of());
                boolean complete = calls.stream().allMatch(c -> c.target() != null && ops.containsKey(c.target()));
                exclusions.put(m.id(), complete ? "not_simple_delegate" : "unsupported_callee");
                if (!calls.isEmpty()) callers.add(new Caller(u.path(), m, calls));
                for (var call : calls) if (call.target() != null && ops.containsKey(call.target()))
                    sites.add(new Site(u.path(), call));
            }
        }
        corpus = new Corpus(sources, ops, sites, exclusions);
    }

    private Operation representation(Operation op, Group group) {
        if (group == Group.READ_KEY) {
            var tokens = FieldEmbedding.terms(inputs.get(op.id()).readers());
            String key = tokens.isEmpty() ? "field:" + op.effect()
                    : "read:" + String.join(",", tokens) + "/" + directions.get(op.id());
            return new Operation(op.id(), key, op.slot(), op.effect());
        }
        return group == Group.EXACT ? new Operation(op.id(), op.effect(), op.slot(), op.effect()) : op;
    }

    private Map<String,Label> labels(Associations a, Group group, boolean training) {
        var labels = new TreeMap<String,Label>();
        if (training) {
            a.roles().clusters().forEach((k, members) -> members.forEach(m -> labels.put(m, new Label(k, 1, "training"))));
        } else {
            for (var op : corpus.operations().values()) {
                var label = group.usesEmbedding()
                        ? a.roles().assignVector(vector(op.id(), group), directions.get(op.id()))
                        : a.roles().assign(representation(op, group));
                labels.put(op.id(), new Label(label.cluster(), label.score(), label.reason()));
            }
        }
        return labels;
    }

    private SortedMap<String,Double> vector(String id, Group group) {
        var input = inputs.get(id);
        var view = group == Group.NO_READ ? input.withoutReaders() : input;
        return vectorCache.computeIfAbsent(view, encoder::normalized);
    }

    private Map<String, Label> predict(Model model) {
        if (model.group().usesEmbedding() && !encoder.modelId().equals(model.encoder()))
            throw new IllegalArgumentException("Embedding provider mismatch");
        return labels(model.associations(), model.group(), false);
    }

    public List<RolePrediction> predictRoles(Model model) {
        var predicted = predict(model);
        return predicted.entrySet().stream().map(e -> new RolePrediction(model.group(), e.getKey(),
                inputs.get(e.getKey()), directions.get(e.getKey()), e.getValue().id(),
                e.getValue().score(), e.getValue().reason())).toList();
    }

    private List<Proof> check(Caller caller, Map<String,Label> labels, String from, String to, Policy policy) {
        var events = new ArrayList<Event>();
        for (var call : caller.calls()) {
            if (call.target() == null || !labels.containsKey(call.target())) continue;
            var op = corpus.operations().get(call.target());
            var label = labels.get(call.target());
            boolean trigger = from.equals(label.id());
            String reason = label.id() == null ? "unassigned_write"
                    : trigger || to.equals(label.id()) ? null : "independent_write";
            events.add(new Event(call.span().start(), trigger, op.slot(), reason, op.chain()));
        }
        if (events.stream().noneMatch(Event::acquire)) return List.of();
        return verifier.check(new Job(caller.method().flow(), caller.method().parameters(), events, 4096), policy);
    }

    // Explicit reference contract for the synthetic counter fixture only.
    public List<Finding> counterContract(Map<String,Long> frequencies) {
        var labels = new TreeMap<String,Label>();
        corpus.operations().forEach((id, op) -> labels.put(id, new Label(op.effect(), 1, "contract")));
        var results = new ArrayList<Finding>();
        for (var caller : callers) {
            var paths = new HashMap<String,List<Proof>>();
            for (var call : caller.calls()) {
                var id = call.target();
                if (id == null || !Integer.valueOf(1).equals(directions.get(id))) continue;
                var from = labels.get(id).id();
                var partner = inputs.get(id).field() + "/-1";
                var proofs = paths.computeIfAbsent(from, k -> check(caller, labels, k, partner, Policy.AFTER));
                var proof = proofs.stream().filter(p -> p.offset() == call.span().start()).findFirst().orElseThrow();
                results.add(new Finding("D", caller.file(), call.span().line(), call.caller(), id, from,
                        frequencies.getOrDefault(id, 0L), null, 1, proof.status(), "counter_contract", null, proof));
            }
        }
        return results;
    }

    public Model fit(Group group) {
        var ops = new TreeMap<String,Operation>();
        corpus.operations().forEach((id, op) -> ops.put(id, representation(op, group)));
        var input = new Corpus(corpus.sources(), ops, corpus.sites(), corpus.exclusions());
        RoleModel roles;
        if (group.usesEmbedding()) {
            var vectors = new TreeMap<String, SortedMap<String, Double>>();
            for (var id : ops.keySet()) vectors.put(id, vector(id, group));
            roles = RoleModel.fitVectors(Mode.LOCAL, 0.70, new TreeMap<>(), vectors,
                    group == Group.NO_DIRECTION ? new TreeMap<>() : new TreeMap<>(directions));
        } else roles = RoleModel.fit(group == Group.VECTOR ? Mode.C : Mode.A, ops.values());
        var a = Associations.fit(input, roles, 3, 0.8);
        var labels = labels(a, group, true);
        var rules = new ArrayList<Rule>();
        for (var candidate : a.rules()) {
            for (Policy direction : List.of(Policy.AFTER, Policy.BEFORE)) {
                var hits = new ArrayList<String>();
                var misses = new ArrayList<String>();
                var gaps = new ArrayList<String>();
                for (var caller : callers) {
                    var paths = check(caller, labels, candidate.trigger(), candidate.required(), direction);
                    if (paths.isEmpty()) continue;
                    var id = caller.method().id();
                    if (paths.stream().anyMatch(p -> p.status().equals("witnessed_deviation"))) misses.add(id);
                    else if (paths.stream().allMatch(p -> p.status().equals("satisfied"))) hits.add(id);
                    else gaps.add(id);
                }
                int n = hits.size() + misses.size() + gaps.size();
                if (n != candidate.eligible()) throw new IllegalStateException("Inconsistent caller denominator");
                double confidence = (double) hits.size() / n;
                rules.add(new Rule(candidate.trigger(), candidate.required(), direction, n, hits, misses, gaps,
                        confidence, hits.size() >= a.minSupport() && confidence >= a.minConfidence()));
            }
        }
        return new Model(group, group.usesEmbedding() ? encoder.modelId() : null, a, List.copyOf(rules));
    }

    public List<Finding> evaluate(Model model) {
        var results = new ArrayList<Finding>();
        var labels = predict(model);
        for (var caller : callers) {
            var paths = new HashMap<Rule,List<Proof>>();
            for (var call : caller.calls()) {
                if (call.target() == null || !labels.containsKey(call.target())) continue;
                var label = labels.get(call.target());
                var matches = model.rules().stream().filter(r -> r.accepted() && r.trigger().equals(label.id())).toList();
                Rule rule = matches.size() == 1 ? matches.getFirst() : null;
                Proof proof = null;
                String reason = null;
                if (label.id() == null) reason = label.reason();
                else if (rule == null) reason = matches.isEmpty() ? "no_rule" : "multiple_rules";
                else {
                    var proofs = paths.computeIfAbsent(rule, r -> check(caller, labels, r.trigger(), r.partner(), r.policy()));
                    proof = proofs.stream().filter(p -> p.offset() == call.span().start()).findFirst().orElseThrow();
                }
                long freq = model.associations().frequencies().getOrDefault(call.target(), 0L);
                var effect = corpus.operations().get(call.target()).effect();
                results.add(new Finding(model.group().name(), caller.file(), call.span().line(), call.caller(),
                        call.target(), effect, freq, label.id(), label.score(),
                        proof == null ? "abstained" : proof.status(), reason, rule, proof));
                if (model.group() == Group.VECTOR) {
                    String status = "abstained";
                    if (rule != null) {
                        boolean present = caller.calls().stream().filter(c -> c.target() != null)
                                .map(c -> labels.get(c.target())).filter(Objects::nonNull)
                                .anyMatch(l -> rule.partner().equals(l.id()));
                        status = present ? "cooccurs" : "missing_item";
                    }
                    results.add(new Finding("UNORDERED", caller.file(), call.span().line(), call.caller(),
                            call.target(), effect, freq, label.id(), label.score(), status, reason, rule, null));
                }
            }
        }
        return results;
    }
}
