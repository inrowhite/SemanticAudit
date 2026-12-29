package org.semanticaudit.verification;

import java.util.*;
import org.semanticaudit.ir.Facts.*;

public final class ProtocolVerifier {
    public enum Policy { LOCK, AFTER, BEFORE }
    public record Event(long offset, boolean acquire, int slot, String reason, List<String> chain) {
        public Event(long offset, boolean acquire, int slot, String reason) {
            this(offset, acquire, slot, reason, List.of());
        }
    }

    // Keep acquisition order (LIFO), but exclude path text from convergence.
    private record Frame(int pc, Map<String,String> variables, Map<String,Boolean> guards,
                         List<Map.Entry<Long,String>> acquired, Set<Long> released,
                         Map<String,Integer> credits, Set<String> allocations, boolean speculative) {
        Frame(State s) {
            this(s.pc, Map.copyOf(s.variables), Map.copyOf(s.guards),
                    s.acquired.entrySet().stream().map(Map.Entry::copyOf).toList(),
                    Set.copyOf(s.released), Map.copyOf(s.credits), Set.copyOf(s.allocations), s.speculative);
        }
    }
    public record Job(Flow flow, List<Parameter> parameters, List<Event> events, int budget) {}
    public record Proof(long offset, String status, String object, List<String> path,
                        List<String> gaps, int exits) {}

    private static final class State {
        int pc;
        final Map<String,String> variables = new HashMap<>();
        final Map<String,Boolean> guards = new HashMap<>();
        final Map<Long,String> acquired = new LinkedHashMap<>();
        final Set<Long> released = new HashSet<>();
        final Map<String,Integer> credits = new HashMap<>();
        final List<String> path = new ArrayList<>();
        final Set<String> allocations = new HashSet<>();
        boolean speculative;

        State(int pc) {
            this.pc = pc;
            variables.put("true", "true");
            variables.put("false", "false");
        }
        State(State s) {
            pc = s.pc;
            variables.putAll(s.variables);
            guards.putAll(s.guards);
            acquired.putAll(s.acquired);
            released.addAll(s.released);
            credits.putAll(s.credits);
            allocations.addAll(s.allocations);
            path.addAll(s.path);
            speculative = s.speculative;
        }
    }

    private static final class Outcome {
        int exits;
        final Set<String> gaps = new TreeSet<>();
        State witness;
        State sample;

        void exit(State s, long id) {
            exits++;
            if (!s.released.contains(id)) {
                if (s.speculative) gaps.add("unproven_guard");
                else if (witness == null) witness = s;
            }
            if (sample == null) sample = s;
        }

        Proof finish(long id) {
            State evidence = witness != null ? witness : sample;
            if (exits == 0 && gaps.isEmpty()) gaps.add("unreached");
            String status = witness != null ? "witnessed_deviation" : gaps.isEmpty() ? "satisfied" : "unknown";
            return new Proof(id, status, evidence == null ? null : evidence.acquired.get(id),
                    evidence == null ? List.of() : List.copyOf(evidence.path), List.copyOf(gaps), exits);
        }
    }

    public List<Proof> check(Job job) {
        return check(job, Policy.LOCK);
    }

    public List<Proof> check(Job job, Policy policy) {
        var outcomes = new TreeMap<Long,Outcome>();
        var events = new HashMap<Long,Event>();
        for (var e : job.events()) {
            events.put(e.offset(), e);
            if (e.acquire()) outcomes.put(e.offset(), new Outcome());
        }
        var initial = new State(job.flow().entry());
        for (int i = 0; i < job.parameters().size(); i++)
            initial.variables.put(job.parameters().get(i).name(), "param[" + i + "]");
        var queue = new ArrayDeque<State>();
        queue.add(initial);
        var visited = new HashSet<Frame>();
        var cycled = new HashSet<Long>();
        int remaining = job.budget();
        while (!queue.isEmpty()) {
            if (--remaining < 0) {
                outcomes.values().forEach(o -> o.gaps.add("budget_exhausted"));
                break;
            }
            var s = queue.pop();
            Node n = job.flow().nodes().get(s.pc);
            // javac may insert a super() call without a source position. It has no
            // trustworthy event key, so stop this path without guessing an offset.
            if (n.span() == null) {
                outcomes.values().forEach(o -> o.gaps.add("generated_or_missing_span:" + n.kind()));
                continue;
            }
            String at = "L" + n.span().line() + " ";
            s.pc = n.next();
            String gap = null;
            switch (n.kind()) {
                case BACK_EDGE -> {
                    if (!visited.add(new Frame(s))) {
                        cycled.addAll(s.acquired.keySet());
                        continue;
                    }
                    s.path.add(at + "repeat " + n.value());
                }
                case EXIT -> {
                    s.path.add("exit " + n.value());
                    s.acquired.keySet().forEach(id -> outcomes.get(id).exit(s, id));
                    continue;
                }
                case THROW, RETURN -> s.path.add(at + n.value());
                case GAP -> gap = n.value();
                case BRANCH -> {
                    String guard = n.value();
                    String identity = s.variables.getOrDefault(guard, "?");
                    boolean opaque = identity.equals("?");
                    Boolean known = switch (identity) {
                        case "true" -> Boolean.TRUE;
                        case "false" -> Boolean.FALSE;
                        default -> opaque ? null : s.guards.get(identity);
                    };
                    for (boolean b : new boolean[]{false, true}) {
                        if (known != null && known != b) continue;
                        var fork = new State(s);
                        if (known == null && opaque) fork.speculative = true;
                        else if (!opaque) fork.guards.put(identity, b);
                        fork.path.add(at + guard + "=" + b);
                        fork.pc = b ? n.next() : n.otherwise();
                        queue.push(fork);
                    }
                    continue;
                }
                case BIND -> {
                    String source = n.operands().getFirst();
                    if (source.startsWith("fresh@") && !s.allocations.add(source))
                        gap = "repeated_allocation";
                    String object = source.startsWith("fresh@") ? source : s.variables.getOrDefault(source, "?");
                    s.variables.put(n.value(), object);
                    // Guard facts stay attached to the value shared by all copies.
                    s.path.add(at + n.value() + "=" + object);
                }
                case CALL -> {
                    var event = events.get(n.span().start());
                    if (event != null && !event.acquire() && "unmodeled_call".equals(event.reason())
                            && s.acquired.isEmpty() && directReturn(job.flow(), n.next())) continue;
                    gap = apply(s, n, event, at, policy);
                }
            }
            if (gap == null) queue.push(s);
            else {
                String reason = at + gap;
                outcomes.values().forEach(o -> o.gaps.add(reason));
            }
        }
        for (long id : cycled) if (outcomes.get(id).exits == 0)
            outcomes.get(id).gaps.add("cycle_without_exit");
        return outcomes.entrySet().stream().map(e -> e.getValue().finish(e.getKey())).toList();
    }

    // A trigger-free prefix and a direct return to EXIT prove that this path
    // cannot visit any tracked site. Joins, back edges and cleanup stay unknown.
    private static boolean directReturn(Flow flow, int pc) {
        var ret = flow.nodes().get(pc);
        if (ret.kind() != Kind.RETURN || ret.span() == null) return false;
        var exit = flow.nodes().get(ret.next());
        return exit.kind() == Kind.EXIT && exit.span() != null;
    }

    private String apply(State s, Node node, Event e, String at, Policy policy) {
        if (e == null) return "unmodeled_call";
        if (policy != Policy.LOCK && "independent_write".equals(e.reason())) return null;
        if (e.reason() != null) return e.reason();
        if (e.slot() >= node.operands().size()) return "invalid_slot";
        String key = e.slot() < 0 ? node.value() : node.operands().get(e.slot());
        String object = s.variables.get(key);
        if (object == null || object.equals("?")) return "unknown_receiver";
        if (!e.chain().isEmpty()) s.path.add(at + "via " + String.join(" -> ", e.chain()));
        if (e.acquire() && s.acquired.containsKey(e.offset())) {
            if (!s.released.remove(e.offset())) return "repeated_outstanding_site";
            s.acquired.remove(e.offset());
        }
        if (policy != Policy.LOCK) {
            if (object.startsWith("param") && s.credits.keySet().stream()
                    .anyMatch(k -> k.startsWith("param") && !k.equals(object))) return "may_alias";
            s.credits.putIfAbsent(object, 0);
            s.path.add(at + (e.acquire() ? "trigger " : "partner ") + object);
            if (policy == Policy.BEFORE) {
                if (!e.acquire()) {
                    if (s.credits.get(object) >= 32) return "credit_limit";
                    s.credits.merge(object, 1, Integer::sum);
                }
                else {
                    s.acquired.put(e.offset(), object);
                    if (s.credits.get(object) > 0) {
                        s.credits.merge(object, -1, Integer::sum);
                        s.released.add(e.offset());
                    }
                }
                return null;
            }
        }
        Long top = null;
        for (var held : s.acquired.entrySet()) {
            if (s.released.contains(held.getKey())) continue;
            String other = held.getValue();
            if (object.equals(other)) top = held.getKey();
            else if (object.startsWith("param") && other.startsWith("param")) return "may_alias";
        }
        if (e.acquire()) s.acquired.put(e.offset(), object);
        else if (top != null) s.released.add(top);
        else if (policy == Policy.LOCK) return "unmatched_release";
        if (policy == Policy.LOCK) s.path.add(at + (e.acquire() ? "acquire " : "release ") + object);
        return null;
    }
}
