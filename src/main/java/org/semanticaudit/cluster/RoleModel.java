package org.semanticaudit.cluster;

import java.util.*;
import org.semanticaudit.semantic.Corpus.Operation;
import org.semanticaudit.semantic.Features;
import org.semanticaudit.semantic.Features.Mode;

public record RoleModel(Mode mode, double cutoff, double margin, SortedMap<String, Double> idf,
                        SortedMap<String, SortedMap<String, Double>> vectors,
                        SortedMap<String, List<String>> clusters, SortedMap<String, Integer> directions) {
    public record Assignment(String cluster, double score, String reason) {}

    public static RoleModel fit(Mode mode, Collection<Operation> operations) {
        var idf = mode == Mode.B ? Features.fitIdf(operations) : new TreeMap<String, Double>();
        var vectors = new TreeMap<String, SortedMap<String, Double>>();
        for (var op : operations) vectors.put(op.id(), Features.encode(mode, op, idf));
        double cutoff = switch (mode) {
            case A -> 1.0;
            case B -> 0.65;
            case C -> 0.8;
            case LOCAL -> throw new IllegalArgumentException("Supply local vectors using fitVectors");
        };
        return fitVectors(mode, cutoff, idf, vectors, new TreeMap<>());
    }

    public static RoleModel fitVectors(Mode mode, double cutoff, SortedMap<String, Double> idf,
                                       SortedMap<String, SortedMap<String, Double>> vectors,
                                       SortedMap<String, Integer> directions) {
        if (!directions.isEmpty() && (!directions.keySet().equals(vectors.keySet())
                || directions.values().stream().anyMatch(d -> d == null || d != 1 && d != -1)))
            throw new IllegalArgumentException("Incomplete direction constraints");
        var groups = CompleteLinkage.fit(cutoff, vectors, directions);
        return new RoleModel(mode, cutoff, 0.05, idf, vectors, groups, directions);
    }

    public Assignment assign(Operation op) {
        return assignVector(Features.encode(mode, op, idf), null);
    }

    public Assignment assignVector(Map<String, Double> v, Integer direction) {
        if (!directions.isEmpty() && (direction == null || direction != 1 && direction != -1))
            return new Assignment(null, 0, "unknown_direction");
        String winner = null;
        double best = Double.NEGATIVE_INFINITY, second = Double.NEGATIVE_INFINITY;
        for (var group : clusters.entrySet()) {
            if (!directions.isEmpty() && !direction.equals(directions.get(group.getKey()))) continue;
            double score = group.getValue().stream()
                    .mapToDouble(id -> Features.cosine(v, vectors.get(id))).min().orElseThrow();
            if (score > best) {
                second = best;
                best = score;
                winner = group.getKey();
            } else second = Math.max(second, score);
        }
        if (winner == null && !directions.isEmpty()) return new Assignment(null, 0, "direction_conflict");
        if (best < cutoff) return new Assignment(null, Math.max(0, best), "below_cutoff");
        if (best - second < margin) return new Assignment(null, best, "ambiguous");
        return new Assignment(winner, best, "matched");
    }
}
