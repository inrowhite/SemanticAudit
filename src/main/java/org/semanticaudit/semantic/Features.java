package org.semanticaudit.semantic;

import java.util.*;
import org.semanticaudit.semantic.Corpus.Operation;

public final class Features {
    private Features() {}
    public enum Mode { A, B, C, LOCAL }

    private static Map<String, Double> grams(String name) {
        var counts = new TreeMap<String, Double>();
        String word = "^" + name.toLowerCase(Locale.ROOT) + "$";
        for (int i = 0; i + 2 <= word.length(); i++)
            counts.merge(word.substring(i, i + 2), 1.0, Double::sum);
        return counts;
    }

    public static SortedMap<String, Double> fitIdf(Collection<Operation> operations) {
        var df = new TreeMap<String, Double>();
        for (var op : operations)
            grams(op.name()).keySet().forEach(g -> df.merge(g, 1.0, Double::sum));
        df.replaceAll((g, count) -> 1 + Math.log((operations.size() + 1.0) / (count + 1)));
        return df;
    }

    public static SortedMap<String, Double> encode(Mode mode, Operation op, Map<String, Double> idf) {
        var v = new TreeMap<String, Double>();
        switch (mode) {
            case LOCAL -> throw new IllegalArgumentException("Use the configured LocalEmbedding provider");
            case A -> v.put(op.name(), 1.0);
            case B -> grams(op.name()).forEach((g, count) -> {
                if (idf.containsKey(g)) v.put(g, count * idf.get(g));
            });
            case C -> {
                v.put("invoke:" + op.effect(), 3.0);
                v.put("signature:" + op.id().substring(op.id().indexOf('(')), 1.0);
                v.put("receiver:" + op.slot(), 1.0);
                v.put("name:" + op.name(), 0.5);
            }
        }
        double norm = Math.sqrt(v.values().stream().mapToDouble(x -> x*x).sum());
        if (norm > 0) v.replaceAll((key, weight) -> weight / norm);
        return v;
    }

    public static double cosine(Map<String, Double> a, Map<String, Double> b) {
        return Math.min(1, a.entrySet().stream()
                .mapToDouble(e -> e.getValue() * b.getOrDefault(e.getKey(), 0.0)).sum());
    }
}
