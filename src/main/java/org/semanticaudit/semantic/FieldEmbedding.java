package org.semanticaudit.semantic;

import java.util.*;

public final class FieldEmbedding implements LocalEmbedding {
    private static final Set<String> GENERIC = Set.of("get", "read", "fetch", "show", "current", "of", "the");
    @Override public String modelId() { return "field-read-v1"; }

    public static SortedSet<String> terms(Collection<String> words) {
        var unique = new TreeSet<String>();
        for (var word : words) {
            String split = word.replaceAll("([a-z0-9])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
            for (String token : split.split("[^\\p{L}\\p{N}]+"))
                if (!token.isEmpty() && !GENERIC.contains(token)) unique.add(token);
        }
        return unique;
    }

    private static void tokens(Map<String, Double> v, String group, Collection<String> words, double weight) {
        var unique = terms(words);
        for (String token : unique) v.put(group + ":" + token, weight / Math.sqrt(unique.size()));
    }

    @Override public Map<String, Double> encode(Input input) {
        var v = new TreeMap<String, Double>();
        tokens(v, "field", List.of(input.field()), 1.5);
        tokens(v, "method", List.of(input.method()), 0.5);
        tokens(v, "read", input.readers(), 3.0);
        v.put("type:" + input.type(), 0.45);
        v.put("source:arg" + input.slot(), 0.45);
        return v;
    }
}
