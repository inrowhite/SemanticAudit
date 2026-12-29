package org.semanticaudit.ir;

import java.util.*;

// Lossless JVM identifiers, with no invented source positions or runtime dispatch.
public final class Structure {
    public static final int VERSION = 2;
    public record Edge(String caller, String target) {}
    public record Match(int sourceTypes, int matchedTypes, int sourceMethods, int matchedMethods,
                        int resolvedSourceCalls, int matchedCalls, int unresolvedSourceCalls, int lambdaAdditionalCalls, ControlMatch control) {}
    private record Control(boolean branch, boolean loop) {}
    public record ControlMatch(int sourceBodies, int compared, int branchAgreements, int loopAgreements,
                               int sourceGaps) {}
    private final Map<String,Control> controls = new HashMap<>();
    private int sourceGaps;
    public void control(String id,boolean branch,boolean loop) {
        controls.put(id,new Control(branch,loop));
    }
    private ControlMatch compareControl(Structure source) {
        int n = 0, branches = 0, loops = 0;
        for (var item : source.controls.entrySet()) {
            var binary = controls.get(item.getKey());
            if (binary == null) continue;
            n++;
            if (binary.branch == item.getValue().branch) branches++;
            if (binary.loop == item.getValue().loop) loops++;
        }
        return new ControlMatch(source.controls.size(),n,branches,loops,source.sourceGaps);
    }
    private final Set<String> types = new HashSet<>();
    private final Set<String> methods = new HashSet<>();
    private final Map<Edge,Integer> edges = new HashMap<>();
    private int unresolved;
    private record Parents(String parent, List<String> interfaces) {}
    private final Map<String,Parents> hierarchy = new HashMap<>();
    private final Set<String> inheritable = new HashSet<>();
    private final Map<String,String> lambdaOwners = new HashMap<>();

    public void parents(String type, String parent, List<String> interfaces) {
        hierarchy.put(type,new Parents(parent,List.copyOf(interfaces)));
    }
    public void inheritedCandidate(String id) { inheritable.add(id); }
    public void lambda(String implementation, String caller) {
        lambdaOwners.merge(implementation,caller,(a,b) -> a.equals(b) ? a : "");
    }
    private String enclosing(String caller) {
        String current = caller;
        for (int i=0; i<32; i++) {
            String outer = lambdaOwners.get(current);
            if (outer == null) return current;
            if (outer.isEmpty()) return caller;
            current = outer;
        }
        return caller;
    }

    public static String id(String owner, String name, String descriptor) {
        return owner.replace('/', '.') + "#" + name + descriptor;
    }

    public boolean addType(String name) { return types.add(name); }
    public boolean addMethod(String id) { return methods.add(id); }
    public void call(String caller, String target) {
        if (target == null) unresolved++;
        else edges.merge(new Edge(caller,target),1,Integer::sum);
    }
    public int types() { return types.size(); }
    public int methods() { return methods.size(); }
    public int internalCalls() {
        return edges.entrySet().stream().filter(e -> methods.contains(e.getKey().target()))
                .mapToInt(Map.Entry::getValue).sum();
    }
    public record Links(int dependencyMatches, int ownerNotSupplied, int declarationNotFound) {}
    public Links links(Structure dependencies) {
        int matched = 0, absent = 0, missing = 0;
        for (var item : edges.entrySet()) {
            String id = item.getKey().target();
            if (methods.contains(id)) continue;
            String owner = id.substring(0,id.indexOf('#'));
            if (!types.contains(owner) && dependencies.methods.contains(id)) matched += item.getValue();
            else if (!types.contains(owner) && !dependencies.types.contains(owner)) absent += item.getValue();
            else missing += item.getValue();
        }
        return new Links(matched,absent,missing);
    }
    // Additional declaration matches within the P11 declarationNotFound bucket.
    public record Inheritance(int superclass, int superinterface, SortedMap<String,Integer> unresolved) {}
    public Inheritance inherited(Structure dependencies) {
        var counts = new TreeMap<String,Integer>();
        var memo = new HashMap<String,String>();
        for (var item : edges.entrySet()) {
            String id = item.getKey().target();
            String owner = id.substring(0,id.indexOf('#'));
            Structure start = types.contains(owner) ? this : dependencies;
            if (!start.types.contains(owner) || start.methods.contains(id)) continue;
            String reason = memo.computeIfAbsent(id,k -> resolve(owner,k.substring(owner.length()),dependencies));
            counts.merge(reason,item.getValue(),Integer::sum);
        }
        int classes = counts.getOrDefault("superclass",0), interfaces = counts.getOrDefault("superinterface",0);
        counts.remove("superclass");
        counts.remove("superinterface");
        return new Inheritance(classes,interfaces,counts);
    }
    private String resolve(String owner,String suffix,Structure deps) {
        if (suffix.startsWith("#<")) return "initializer";
        var seen = new HashSet<String>();
        var queue = new ArrayDeque<String>();
        String current = owner;
        while (current != null && !current.equals("java.lang.Object")) {
            if (!seen.add(current)) return "hierarchy_cycle";
            if (seen.size()>256) return "hierarchy_limit";
            Structure index = types.contains(current) ? this : deps;
            if (!current.equals(owner) && index.methods.contains(current+suffix))
                return index.inheritable.contains(current+suffix) ? "superclass" : "access_uncertain";
            var parents = index.hierarchy.get(current);
            if (parents == null) return "missing_ancestor";
            queue.addAll(parents.interfaces());
            current = parents.parent();
        }
        int matches = 0;
        while (!queue.isEmpty()) {
            String name = queue.remove();
            if (!seen.add(name)) continue;
            if (seen.size()>256) return "hierarchy_limit";
            Structure index = types.contains(name) ? this : deps;
            var parents = index.hierarchy.get(name);
            if (parents == null) return "missing_ancestor";
            if (index.inheritable.contains(name+suffix)) matches++;
            else queue.addAll(parents.interfaces());
        }
        return matches == 1 ? "superinterface" : matches > 1 ? "ambiguous_interfaces" : "no_declaration";
    }

    public static Structure source(List<Facts.Unit> units) {
        var result = new Structure();
        for (var u : units) {
            if (!u.problems().isEmpty()) throw new IllegalArgumentException("Source snapshot contains diagnostics");
            u.types().forEach(t -> result.addType(t.name()));
            for (var method : u.methods()) {
                result.addMethod(method.id());
                if (method.flow() == null) continue;
                var nodes = method.flow().nodes();
                result.control(method.id(),nodes.stream().anyMatch(n -> n.kind()==Facts.Kind.BRANCH),
                        nodes.stream().anyMatch(n -> n.kind()==Facts.Kind.BACK_EDGE));
                if (nodes.stream().anyMatch(n -> n.kind()==Facts.Kind.GAP)) result.sourceGaps++;
            }
            u.calls().forEach(c -> result.call(c.caller(),c.target()));
        }
        return result;
    }
    public Match compare(Structure source) {
        int calls = 0, matched = 0;
        for (var e : source.edges.entrySet()) {
            calls += e.getValue();
            matched += Math.min(e.getValue(), edges.getOrDefault(e.getKey(),0));
        }
        var extras = new HashMap<Edge,Integer>();
        edges.forEach((edge,n) -> {
            String outer = enclosing(edge.caller());
            int surplus = n-source.edges.getOrDefault(edge,0);
            if (!outer.equals(edge.caller()) && surplus > 0)
                extras.merge(new Edge(outer,edge.target()),surplus,Integer::sum);
        });
        int additional = 0;
        for (var e : extras.entrySet()) {
            int need = source.edges.getOrDefault(e.getKey(),0)-edges.getOrDefault(e.getKey(),0);
            additional += Math.min(Math.max(0,need),e.getValue());
        }
        return new Match(source.types(), (int) source.types.stream().filter(types::contains).count(),
                source.methods(), (int) source.methods.stream().filter(methods::contains).count(),
                calls, matched, source.unresolved, additional,compareControl(source));
    }
}
