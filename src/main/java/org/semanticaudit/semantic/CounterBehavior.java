package org.semanticaudit.semantic;

import java.util.*;
import org.semanticaudit.ir.Facts;
import org.semanticaudit.ir.Facts.Unit;
import org.semanticaudit.semantic.Corpus.Operation;

// A local counter effect is not a business role. Slot -1 denotes the implicit receiver.
public final class CounterBehavior {
    private CounterBehavior() {}
    public record Effect(String field, String type, int slot, int delta, List<String> chain) {
        public Effect { chain = List.copyOf(chain); }
        public String shape() { return type + "/" + slot + "/" + delta + "/" + chain.size(); }
    }
    public record View(Effect effect,String reason) {
        public static View skip(String reason) { return new View(null,reason); }
    }
    public record Row(String id, View source, View binary, String status, Double cosine,
                      String binaryShape, String binaryVectorHash) {}
    public record Report(int version, int ir, String encoder, String snapshot, String archive,
                         int release, int generated, SortedMap<String,Integer> counts, List<Row> rows) {}

    public static SortedMap<String,View> source(List<Unit> units) {
        var views = new TreeMap<String,View>();
        var writes = new TreeMap<String,Operation>();
        for (var unit : units) {
            if (!unit.problems().isEmpty()) throw new IllegalArgumentException("Incomplete source");
            for (var m : unit.methods()) {
                if (m.name().startsWith("<")) continue;
                var w = m.mutation();
                View view = View.skip("unsupported_source");
                if (w != null) {
                    writes.put(m.id(),new Operation(m.id(),m.name(),w.slot(),w.fieldId()));
                    view = new View(new Effect(w.fieldId(),w.fieldType(),w.slot(),w.delta(),List.of()),null);
                } else if (m.returnedField()!=null && m.parameters().isEmpty()
                        && Set.of("int","long").contains(m.returns())) {
                    view = new View(new Effect(m.returnedField(),m.returns(),-1,0,List.of()),null);
                }
                if (views.put(m.id(),view)!=null) throw new IllegalArgumentException("Duplicate source method");
            }
        }
        Corpus.composeWrites(units,writes);
        for (var op : writes.values()) if (!op.chain().isEmpty()) {
            var leaf = views.get(op.chain().getLast()).effect();
            views.put(op.id(),new View(new Effect(leaf.field(),leaf.type(),op.slot(),leaf.delta(),op.chain()),null));
        }
        return views;
    }

    private static String name(String id) { return id.substring(id.indexOf('#')+1,id.indexOf('(')); }

    // Build the reader index separately on each side. Never fill missing binary facts from source.
    public static SortedMap<String,SortedMap<String,Double>> vectors(Map<String,View> views) {
        var readers = new HashMap<String,SortedSet<String>>();
        views.forEach((id,v) -> {
            var e = v.effect();
            if (e!=null && e.delta()==0) readers.computeIfAbsent(e.field(),k -> new TreeSet<>()).add(name(id));
        });
        var result = new TreeMap<String,SortedMap<String,Double>>();
        var encoder = new FieldEmbedding();
        views.forEach((id,v) -> {
            var e = v.effect();
            if (e==null || e.delta()==0) return;
            String field = e.field().substring(e.field().lastIndexOf('#')+1);
            var input = new LocalEmbedding.Input(name(id),field,e.type(),e.slot(),
                    List.copyOf(readers.getOrDefault(e.field(),Collections.emptySortedSet())));
            result.put(id,encoder.normalized(input));
        });
        return result;
    }

    public static Report compare(String snapshot, String archive, int release, int generated,
                                 Map<String,View> source, Map<String,View> binary) {
        var left = vectors(source);
        var right = vectors(binary);
        var counts = new TreeMap<String,Integer>();
        var rows = new ArrayList<Row>();
        var ids = new TreeSet<>(source.keySet());
        ids.addAll(binary.keySet());
        if (Collections.disjoint(source.keySet(),binary.keySet()))
            throw new IllegalArgumentException("No shared method signatures");
        for (String id : ids) {
            var a = source.get(id);
            var b = binary.get(id);
            String status;
            if (a==null) status = "missing_source";
            else if (b==null) status = "missing_binary";
            else if (a.effect()==null) status = b.effect()==null ? "both_unknown" : "binary_only";
            else if (b.effect()==null) status = "source_only";
            else status = a.effect().equals(b.effect()) ? "match" : "different";
            Double cosine = left.containsKey(id) && right.containsKey(id)
                    ? Features.cosine(left.get(id),right.get(id)) : null;
            counts.merge(status,1,Integer::sum);
            String shape = b==null || b.effect()==null ? null : b.effect().shape();
            String vectorHash = right.containsKey(id) ? Facts.digest(right.get(id).toString()
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8)) : null;
            rows.add(new Row(id,a,b,status,cosine,shape,vectorHash));
        }
        return new Report(1,Facts.VERSION,new FieldEmbedding().modelId(),snapshot,archive,release,generated,
                counts,List.copyOf(rows));
    }
}
