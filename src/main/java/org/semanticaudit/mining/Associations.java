package org.semanticaudit.mining;

import java.util.*;
import org.semanticaudit.cluster.RoleModel;
import org.semanticaudit.cluster.RoleModel.Assignment;
import org.semanticaudit.semantic.Corpus;
import org.semanticaudit.semantic.Features.Mode;

public record Associations(RoleModel roles, int minSupport, double minConfidence,
                           List<Rule> rules, SortedMap<String, Long> frequencies) {
    public record Rule(String trigger, String required, int support, int eligible,
                       double confidence, List<String> examples, List<String> counterexamples) {}
    public record Result(String file, long line, long offset, String caller, String target,
                         long trainingFrequency, String status, List<String> missing) {}
    public record Evaluation(Mode mode, SortedMap<String, Assignment> assignments, List<Result> results) {}

    private static SortedMap<String, Set<String>> transactions(Corpus corpus, Map<String, String> labels) {
        var tx = new TreeMap<String, Set<String>>();
        for (var site : corpus.sites()) {
            var call = site.call();
            tx.computeIfAbsent(call.caller(), k -> new TreeSet<>()).add(labels.get(call.target()));
        }
        return tx;
    }

    public static Associations fit(Corpus corpus, Mode mode, int minSupport, double minConfidence) {
        return fit(corpus, RoleModel.fit(mode, corpus.operations().values()), minSupport, minConfidence);
    }

    public static Associations fit(Corpus corpus, RoleModel model, int minSupport, double minConfidence) {
        var labels = new TreeMap<String, String>();
        model.clusters().forEach((id, members) -> members.forEach(m -> labels.put(m, id)));
        var counts = new TreeMap<String, Long>();
        for (var site : corpus.sites()) counts.merge(site.call().target(), 1L, Long::sum);
        var tx = transactions(corpus, labels);
        var byRole = new TreeMap<String, Set<String>>();
        tx.forEach((caller, items) -> items.forEach(item ->
                byRole.computeIfAbsent(item, k -> new TreeSet<>()).add(caller)));
        var rules = new ArrayList<Rule>();
        for (var entry : byRole.entrySet()) {
            var callers = entry.getValue();
            var candidates = new TreeSet<String>();
            callers.forEach(c -> candidates.addAll(tx.get(c)));
            candidates.remove(entry.getKey());
            for (String other : candidates) {
                var hits = callers.stream().filter(c -> tx.get(c).contains(other)).toList();
                double confidence = (double) hits.size() / callers.size();
                if (hits.size() >= minSupport && confidence >= minConfidence) {
                    var misses = callers.stream().filter(c -> !tx.get(c).contains(other)).toList();
                    rules.add(new Rule(entry.getKey(), other, hits.size(), callers.size(),
                            confidence, hits, misses));
                }
            }
        }
        return new Associations(model, minSupport, minConfidence, List.copyOf(rules), counts);
    }

    public Evaluation evaluate(Corpus corpus) {
        var assignments = new TreeMap<String, Assignment>();
        corpus.operations().forEach((id, op) -> assignments.put(id, roles.assign(op)));
        return evaluate(corpus, assignments);
    }

    public Evaluation evaluate(Corpus corpus, SortedMap<String, Assignment> assignments) {
        var labels = new TreeMap<String, String>();
        assignments.forEach((id, a) -> labels.put(id, Objects.requireNonNullElse(a.cluster(), "")));
        var tx = transactions(corpus, labels);
        var results = new ArrayList<Result>();
        for (var site : corpus.sites()) {
            var c = site.call();
            String role = labels.get(c.target());
            var present = tx.get(c.caller());
            var applicable = rules.stream().filter(r -> r.trigger().equals(role)).toList();
            var missing = applicable.stream().map(Rule::required).filter(r -> !present.contains(r)).toList();
            String status;
            if (role.isEmpty()) status = "unassigned";
            else if (applicable.isEmpty()) status = "no_rule";
            else if (missing.isEmpty()) status = "cooccurs";
            else if (present.contains("") || !"not_simple_delegate".equals(corpus.exclusions().get(c.caller())))
                status = "unknown";
            else status = "missing_item";
            results.add(new Result(site.file(), c.span().line(), c.span().start(), c.caller(), c.target(),
                    frequencies.getOrDefault(c.target(), 0L), status, missing));
        }
        return new Evaluation(roles.mode(), assignments, List.copyOf(results));
    }
}
