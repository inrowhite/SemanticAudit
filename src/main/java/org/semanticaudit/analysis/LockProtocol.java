package org.semanticaudit.analysis;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;
import org.semanticaudit.ir.Facts.*;
import org.semanticaudit.cluster.RoleModel.Assignment;
import org.semanticaudit.mining.Associations;
import org.semanticaudit.semantic.Corpus;
import org.semanticaudit.storage.ProofCache;
import org.semanticaudit.verification.ProtocolVerifier.*;

public final class LockProtocol {
    private static final String LOCK = "java.util.concurrent.locks.Lock#lock()V";
    private static final String UNLOCK = "java.util.concurrent.locks.Lock#unlock()V";
    public static final int DEFAULT_BUDGET = 4096;

    public record Rule(String acquire, String release, int eligible, List<String> supported,
                       List<String> violated, List<String> unknown, double confidence, boolean accepted) {}
    public record Finding(String mode, String file, String sourceHash, String caller, String target,
                          long line, long column, String status, String effect, Assignment role,
                          Rule rule, Proof evidence, String reason) {}
    private record Bound(Call call, Event event, Assignment role, String effect) {}

    private static Bound bind(Call call, Corpus corpus, Associations c, boolean training) {
        if (call.target() == null)
            return new Bound(call, new Event(call.span().start(), false, -1, call.resolution()), null, null);
        var op = corpus.operations().get(call.target());
        String effect = op == null ? call.target() : op.effect();
        boolean acquire = LOCK.equals(effect);
        String gap = (acquire || UNLOCK.equals(effect)) ? null : "unmodeled_call";
        Assignment role = null;
        if (op != null && c != null) {
            if (training) {
                for (var group : c.roles().clusters().entrySet())
                    if (group.getValue().contains(op.id())) role = new Assignment(group.getKey(), 1, "training");
            } else role = c.roles().assign(op);
        }
        if (op == null && "summary_unresolved_or_depth_limit".equals(corpus.exclusions().get(call.target())))
            gap = "summary_unresolved_or_depth_limit";
        var event = new Event(call.span().start(), acquire, op == null ? -1 : op.slot(), gap,
                op == null ? List.of() : op.chain());
        return new Bound(call, event, role, effect);
    }

    private static boolean matches(Bound b, String cluster) {
        return b.role() != null && cluster.equals(b.role().cluster());
    }

    private static List<Event> events(List<Bound> calls, String acquire, String release) {
        var result = new ArrayList<Event>();
        for (var b : calls) {
            Event e = b.event();
            if (acquire != null && e.reason() == null && !matches(b, e.acquire() ? acquire : release))
                e = new Event(e.offset(), e.acquire(), e.slot(), "outside_learned_pair");
            result.add(e);
        }
        return result;
    }

    private static Map<String,List<Bound>> index(Unit unit, Corpus corpus, Associations c, boolean training) {
        return unit.calls().stream().filter(call -> !corpus.operations().containsKey(call.caller()))
                .map(call -> bind(call, corpus, c, training))
                .collect(Collectors.groupingBy(b -> b.call().caller()));
    }

    private static boolean homogeneous(Associations c, Corpus corpus, String cluster, String effect) {
        return c.roles().clusters().get(cluster).stream()
                .allMatch(id -> effect.equals(corpus.operations().get(id).effect()));
    }

    // Co-occurrence proposes pairs. Only verified callers count towards protocol support.
    public static List<Rule> mine(List<Unit> units, Corpus corpus, Associations c) throws IOException {
        var rules = new ArrayList<Rule>();
        for (var pair : c.rules()) {
            if (!homogeneous(c, corpus, pair.trigger(), LOCK)
                    || !homogeneous(c, corpus, pair.required(), UNLOCK)) continue;
            var support = new ArrayList<String>();
            var violations = new ArrayList<String>();
            var unknown = new ArrayList<String>();
            for (var unit : units) {
                var index = index(unit, corpus, c, true);
                for (var method : unit.methods()) {
                    var calls = index.getOrDefault(method.id(), List.of());
                    var sites = calls.stream().filter(b -> matches(b, pair.trigger()))
                            .map(b -> b.event().offset()).toList();
                    if (sites.isEmpty()) continue;
                    var job = new Job(method.flow(), method.parameters(),
                            events(calls, pair.trigger(), pair.required()), DEFAULT_BUDGET);
                    var proofs = new ProofCache(null).check(job).stream()
                            .filter(p -> sites.contains(p.offset())).toList();
                    if (proofs.stream().anyMatch(p -> p.status().equals("witnessed_deviation")))
                        violations.add(method.id());
                    else if (proofs.size() == sites.size() && proofs.stream().allMatch(p -> p.status().equals("satisfied")))
                        support.add(method.id());
                    else unknown.add(method.id());
                }
            }
            int n = support.size() + violations.size() + unknown.size();
            double confidence = n == 0 ? 0 : (double) support.size() / n;
            rules.add(new Rule(pair.trigger(), pair.required(), n, support, violations, unknown,
                    confidence, support.size() >= c.minSupport() && confidence >= c.minConfidence()));
        }
        return List.copyOf(rules);
    }

    public static List<Finding> verify(List<Unit> units, Corpus corpus, Associations c,
                                       List<Rule> rules, int budget, ProofCache cache) throws IOException {
        var results = new ArrayList<Finding>();
        for (var unit : units) {
            var index = index(unit, corpus, c, false);
            for (var method : unit.methods()) {
                var calls = index.getOrDefault(method.id(), List.of());
                var jobs = new HashMap<Job,List<Proof>>();
                for (var b : calls) {
                    if (!b.event().acquire()) continue;
                    var selected = rules.stream().filter(r -> r.accepted() && matches(b, r.acquire())).toList();
                    for (String mode : List.of("D", "Proposed")) {
                        Rule rule = mode.equals("Proposed") && selected.size() == 1 ? selected.getFirst() : null;
                        Proof proof = null;
                        String reason = null;
                        String status;
                        if (mode.equals("Proposed") && rule == null) {
                            status = "abstained";
                            reason = selected.isEmpty() ? "no_accepted_pair" : "ambiguous_pairs";
                        } else if (!unit.problems().isEmpty()) {
                            status = "unknown";
                            reason = "file_diagnostics";
                        } else {
                            var bound = rule == null ? events(calls, null, null)
                                    : events(calls, rule.acquire(), rule.release());
                            var job = new Job(method.flow(), method.parameters(), bound, budget);
                            if (!jobs.containsKey(job)) jobs.put(job, cache.check(job));
                            proof = jobs.get(job).stream().filter(p -> p.offset() == b.event().offset())
                                    .findFirst().orElseThrow();
                            status = proof.status();
                        }
                        var loc = b.call().span();
                        results.add(new Finding(mode, unit.path(), unit.sha256(), method.id(), b.call().target(),
                                loc.line(), loc.column(), status, b.effect(), mode.equals("D") ? null : b.role(),
                                rule, proof, reason));
                    }
                }
            }
        }
        return List.copyOf(results);
    }
}
