package org.semanticaudit.semantic;

import java.util.*;
import org.semanticaudit.ir.Facts.*;

// An offline provider receives one operation and its direct readers, never callers or labels.
public interface LocalEmbedding {
    record Input(String method, String field, String type, int slot, List<String> readers) {
        public Input { readers = List.copyOf(readers); }
        public Input withoutReaders() { return new Input(method, field, type, slot, List.of()); }
    }
    String modelId();
    Map<String, Double> encode(Input input);

    default SortedMap<String, Double> normalized(Input input) {
        var v = new TreeMap<>(encode(input));
        double norm = Math.sqrt(v.values().stream().mapToDouble(x -> x*x).sum());
        if (!Double.isFinite(norm) || norm == 0) throw new IllegalArgumentException("Invalid embedding");
        v.replaceAll((k, x) -> x / norm);
        return Collections.unmodifiableSortedMap(v);
    }

    static Map<String, Input> inputs(List<Unit> units) {
        var readers = new HashMap<String, SortedSet<String>>();
        for (var u : units) for (var m : u.methods()) {
            if (m.returnedField() != null)
                readers.computeIfAbsent(m.returnedField(), k -> new TreeSet<>()).add(m.name());
        }
        var inputs = new TreeMap<String, Input>();
        for (var u : units) for (var m : u.methods()) {
            var w = m.mutation();
            if (w != null) inputs.put(m.id(), new Input(m.name(), w.field(), w.fieldType(), w.slot(),
                    List.copyOf(readers.getOrDefault(w.fieldId(), Collections.emptySortedSet()))));
        }
        return inputs;
    }
}
