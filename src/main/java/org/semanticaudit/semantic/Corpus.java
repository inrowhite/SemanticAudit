package org.semanticaudit.semantic;

import java.util.*;
import org.semanticaudit.ir.Facts.*;

public record Corpus(SortedMap<String, String> sources, SortedMap<String, Operation> operations, List<Site> sites,
                     SortedMap<String, String> exclusions) {
    public record Operation(String id, String name, int slot, String effect, List<String> chain) {
        public Operation(String id, String name, int slot, String effect) {
            this(id, name, slot, effect, List.of());
        }
    }

    private record Forward(Method method, String target) {}

    private static void compose(Map<String,Forward> pending, Map<String,Operation> operations,
                                Map<String,String> exclusions) {
        // Bounded bottom-up composition. Never use an unresolved or virtual delegate.
        for (int depth = 0; depth < 16; depth++) {
            var ready = new ArrayList<Operation>();
            for (var edge : pending.values()) {
                var inner = operations.get(edge.target());
                if (inner == null) continue;
                var m = edge.method();
                var call = m.flow().nodes().get(m.flow().entry());
                if (call.kind() != Kind.CALL || inner.slot() >= call.operands().size()) continue;
                String argument = call.operands().get(inner.slot());
                for (int i = 0; i < m.parameters().size(); i++) {
                    if (!m.parameters().get(i).name().equals(argument)) continue;
                    var chain = new ArrayList<String>();
                    chain.add(inner.id());
                    chain.addAll(inner.chain());
                    ready.add(new Operation(m.id(), m.name(), i, inner.effect(), List.copyOf(chain)));
                }
            }
            if (ready.isEmpty()) break;
            for (var op : ready) {
                operations.put(op.id(), op);
                pending.remove(op.id());
                exclusions.remove(op.id());
            }
        }
        pending.keySet().forEach(id -> exclusions.put(id, "summary_unresolved_or_depth_limit"));
    }
    public static void composeWrites(List<Unit> units, Map<String,Operation> operations) {
        var pending = new TreeMap<String,Forward>();
        for (var unit : units) {
            var calls = new HashMap<String,List<Call>>();
            for (var c : unit.calls()) calls.computeIfAbsent(c.caller(), k -> new ArrayList<>()).add(c);
            for (var m : unit.methods()) {
                var body = calls.getOrDefault(m.id(), List.of());
                if (m.forwarding() && body.size() == 1 && body.getFirst().target() != null)
                    pending.put(m.id(), new Forward(m, body.getFirst().target()));
            }
        }
        compose(pending, operations, new TreeMap<>());
    }

    public record Site(String file, Call call) {}

    public static Corpus extract(List<Unit> units) {
        var sources = new TreeMap<String, String>();
        var operations = new TreeMap<String, Operation>();
        var exclusions = new TreeMap<String, String>();
        var pending = new TreeMap<String,Forward>();
        var sites = new ArrayList<Site>();
        for (var unit : units) {
            sources.put(unit.path(), unit.sha256());
            var calls = new TreeMap<String, List<Call>>();
            for (var call : unit.calls()) {
                calls.computeIfAbsent(call.caller(), k -> new ArrayList<>()).add(call);
            }
            for (var method : unit.methods()) {
                var body = calls.getOrDefault(method.id(), List.of());
                if (method.forwarding() && body.size() == 1 && body.getFirst().target() != null
                        && unit.problems().isEmpty())
                    pending.put(method.id(), new Forward(method, body.getFirst().target()));
                if (method.delegateSlot() != null && body.size() == 1 && body.getFirst().target() != null
                        && unit.problems().isEmpty()) {
                    operations.put(method.id(), new Operation(method.id(), method.name(),
                            method.delegateSlot(), body.getFirst().target()));
                } else {
                    exclusions.put(method.id(), unit.problems().isEmpty() ? "not_simple_delegate" : "file_diagnostics");
                }
            }
        }
        compose(pending, operations, exclusions);
        for (var unit : units) {
            for (var call : unit.calls()) {
                if (operations.containsKey(call.caller())) continue;
                if (call.target() != null && operations.containsKey(call.target())) sites.add(new Site(unit.path(), call));
                else if (call.target() == null) exclusions.put(call.caller(), call.resolution());
                else if (!operations.containsKey(call.caller()) && exclusions.containsKey(call.target()))
                    exclusions.compute(call.caller(), (id, old) -> old != null && old.startsWith("summary_") ? old : "unsupported_callee");
            }
        }
        return new Corpus(sources, operations, List.copyOf(sites), exclusions);
    }
}
