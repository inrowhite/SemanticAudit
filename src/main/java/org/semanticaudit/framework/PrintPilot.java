package org.semanticaudit.framework;

import java.util.*;
import java.util.regex.Pattern;
import org.semanticaudit.ir.Facts.*;

// Closed fixture contract. Does not discover application endpoints or execute SpEL.
public final class PrintPilot {
    private static final String PREFIX = "pilot.Pilot$";
    private static final Pattern VALUE = Pattern.compile("@(\\w+)\\((?:value\\s*=\\s*)?\"([^\"]*)\"\\)");
    private static final Pattern READY = Pattern.compile("@checks\\.ready\\(#p(\\d{1,3}),#p(\\d{1,3})\\)");
    private static final Pattern PARAM = Pattern.compile("#\\{(\\w+)}");

    public record Step(String boundary, String method, long line, List<String> arguments) {}
    public record Binding(String origin, String actor, String job, long line, String comparison) {}
    public record Trace(String route, String status, List<Step> steps, List<String> events,
                        List<Binding> bindings, List<String> gaps) {}
    public record Report(int version, String fixture, String sha256, String jdk, List<String> assumptions,
                         Map<String,Trace> cases, Trace incompleteProfile) {}

    private final Unit unit;
    private final Map<String,Method> methods = new TreeMap<>();
    private final Map<Long,Call> calls = new HashMap<>();
    private final boolean enabled;

    public PrintPilot(Unit unit) {
        this.unit = unit;
        if (!unit.packageName().equals("pilot") || !unit.path().equals("Pilot.java") || !unit.problems().isEmpty())
            throw new IllegalArgumentException("Expected clean pilot/Pilot.java fixture: " + unit.problems());
        for (var method : unit.methods()) methods.put(method.id(), method);
        for (var call : unit.calls()) calls.put(call.span().start(), call);
        enabled = marked("Settings", "EnableMethodSecurity");
    }

    private boolean marked(String type, String annotation) {
        return unit.types().stream().anyMatch(t -> t.name().equals(PREFIX + type)
                && t.annotations().stream().anyMatch(a -> a.equals("@" + annotation)
                || a.equals("@" + annotation + "()")));
    }

    private static String value(List<String> annotations, String key) {
        for (var annotation : annotations) {
            var match = VALUE.matcher(annotation);
            if (match.matches() && key.equals(match.group(1))) return match.group(2);
        }
        return null;
    }

    public Report report() {
        if (!marked("Counter","RestController") || !marked("Desk","Service") || !marked("Tickets","Mapper"))
            throw new IllegalArgumentException("Unexpected print fixture declarations");
        var cases = new TreeMap<String,Trace>();
        Trace incomplete = null;
        for (var method : methods.values()) {
            if (!method.owner().equals(PREFIX + "Counter")) continue;
            String route = value(method.annotations(), "GetMapping");
            if (route == null) continue;
            if (cases.put(route, trace(route, method, true, false)) != null)
                throw new IllegalArgumentException("Duplicate route");
            if (Set.of("/preview", "/manual", "/local").contains(route))
                cases.put("blank" + route, trace(route, method, true, true));
            if (route.equals("/preview")) incomplete = trace(route, method, false, false);
        }
        if (incomplete == null) throw new IllegalArgumentException("No preview mapping");
        return new Report(1, unit.path(), unit.sha256(), Runtime.version().toString(), List.of(
                "MockMvc interceptor registered", "Desk injected through Spring proxy",
                "Checks requires two nonblank values", "MyBatis query plugin registered"), cases, incomplete);
    }

    private Trace trace(String route, Method entry, boolean knownConfig, boolean blank) {
        var state = new State(knownConfig, Map.of("actor","A","job", blank ? "" : "J","other","B"));
        state.events.add("mvc:" + route);
        var params = entry.parameters().stream().map(p -> value(p.annotations(), "RequestParam")).toList();
        state.visit(entry, params, "mvc", entry.span().line());
        if (!state.stopped && state.query == null) state.gap("no_modeled_query");
        var bindings = new ArrayList<Binding>();
        for (var event : state.checks) {
            String comparison = "no_query";
            if (state.query != null) {
                boolean actor = event.actor().equals(state.query.get(0));
                boolean job = event.job().equals(state.query.get(1));
                comparison = actor && job ? "same_pair" : actor ? "different_job"
                        : job ? "different_actor" : "different_pair";
            }
            bindings.add(new Binding(event.origin(), event.actor(), event.job(), event.line(), comparison));
        }
        String status = !state.gaps.isEmpty() ? "unknown" : state.stopped ? "input_rejected" : "query_predicted";
        return new Trace(route, status, state.steps, state.events, bindings, state.gaps);
    }

    private final class State {
        final boolean knownConfig;
        final Map<String,String> request;
        final List<Step> steps = new ArrayList<>();
        final List<String> events = new ArrayList<>();
        final List<Binding> checks = new ArrayList<>();
        final List<String> gaps = new ArrayList<>();
        List<String> query;
        boolean stopped;

        State(boolean knownConfig, Map<String,String> request) {
            this.knownConfig = knownConfig;
            this.request = request;
        }

        void gap(String reason) { gaps.add(reason); stopped = true; }

        void check(String kind, String actor, String job, long line) {
            checks.add(new Binding(kind, actor, job, line, ""));
            var a = request.get(actor);
            var j = request.get(job);
            events.add(kind + ":" + a + ":" + j);
            stopped = a.isBlank() || j.isBlank();
        }

        void visit(Method method, List<String> args, String edge, long line) {
            if (steps.size() >= 12) { gap("step_budget"); return; }
            if (args.size() != method.parameters().size() ||
                    args.stream().anyMatch(a -> a == null || !request.containsKey(a))) {
                gap("unresolved_binding"); return;
            }
            steps.add(new Step(edge, method.id(), line, args));
            if (edge.equals("mapper")) { query(method, args); return; }
            if (edge.equals("explicit")) {
                if (args.size() != 2) gap("unsupported_check");
                else check(edge, args.get(0), args.get(1), line);
                return;
            }
            if (edge.equals("proxy")) {
                if (!knownConfig || !enabled) { gap("method_configuration_unknown"); return; }
                String expression = value(method.annotations(), "PreAuthorize");
                if (expression != null) {
                    var match = READY.matcher(expression);
                    if (!match.matches()) { gap("unsupported_expression"); return; }
                    int a = Integer.parseInt(match.group(1)), j = Integer.parseInt(match.group(2));
                    if (Math.max(a,j) >= args.size()) { gap("invalid_parameter_index"); return; }
                    check("implicit", args.get(a), args.get(j), method.span().line());
                } else if (method.annotations().stream().anyMatch(s -> s.startsWith("@PreAuthorize"))) {
                    gap("unparsed_annotation"); return;
                }
            }
            if (stopped) return;
            var frame = new HashMap<String,String>();
            for (int i = 0; i < args.size(); i++) frame.put(method.parameters().get(i).name(), args.get(i));
            var flow = method.flow();
            if (flow == null) { gap("no_method_body"); return; }
            for (int pc = flow.entry(); !stopped;) {
                var n = flow.nodes().get(pc);
                if (n.kind() == Kind.EXIT) return;
                if (n.kind() != Kind.CALL) { gap("unsupported_flow_" + n.kind()); return; }
                var call = calls.get(n.span().start());
                if (call == null || call.target() == null || !methods.containsKey(call.target())) {
                    gap("unresolved_call"); return;
                }
                var target = methods.get(call.target());
                String boundary;
                if (target.owner().equals(PREFIX + "Desk") && call.select().startsWith("desk.")) boundary = "proxy";
                else if (target.owner().equals(method.owner()) && call.select().startsWith("this.")) boundary = "self";
                else if (target.owner().equals(PREFIX + "Checks") && target.name().equals("require")) boundary = "explicit";
                else if (target.owner().equals(PREFIX + "Tickets")) boundary = "mapper";
                else { gap("unmodeled_boundary"); return; }
                visit(target, n.operands().stream().map(frame::get).toList(), boundary, n.span().line());
                pc = n.next();
            }
        }

        void query(Method method, List<String> args) {
            var names = new HashMap<String,String>();
            for (int i = 0; i < args.size(); i++) {
                var param = value(method.parameters().get(i).annotations(), "Param");
                if (param == null || names.put(param,args.get(i)) != null) { gap("mapper_param"); return; }
            }
            var sql = value(method.annotations(), "Select");
            if (sql == null || query != null) { gap("unsupported_mapping"); return; }
            var order = PARAM.matcher(sql).results().map(m -> m.group(1)).toList();
            if (!order.equals(List.of("actor","job")) || !names.keySet().containsAll(order)) {
                gap("mapper_binding"); return;
            }
            query = order.stream().map(names::get).toList();
            events.add("query:" + request.get(query.get(0)) + ":" + request.get(query.get(1)));
        }
    }
}
