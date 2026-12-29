package org.semanticaudit.source;

import com.sun.source.tree.*;
import com.sun.source.util.*;
import java.util.*;
import java.util.function.Function;
import javax.lang.model.element.*;
import javax.lang.model.type.*;
import javax.lang.model.util.Types;
import org.semanticaudit.ir.Facts.*;

// Construct backwards so normal, return and throw continuations can share suffixes.
final class FlowBuilder {
    private final List<Node> nodes = new ArrayList<>();
    private final Function<Tree, Span> span;
    private final Trees trees;
    private final TreePath method;
    private static final class TooLarge extends RuntimeException {}

    private final Types types;

    FlowBuilder(Types types, Function<Tree, Span> span, Trees trees, TreePath method) {
        this.types = types;
        this.span = span;
        this.trees = trees;
        this.method = method;
    }

    Flow build(BlockTree body) {
        if (body == null) return null;
        try {
            int normal = add(Kind.EXIT, body, "normal", -1);
            int ret = add(Kind.EXIT, body, "return", -1);
            int thrown = add(Kind.EXIT, body, "throw", -1);
            int entry = lower(body, normal, new Targets(ret, r -> gap(r, "possible_ownership_transfer"), ex -> thrown, -1, -1));
            return new Flow(entry, List.copyOf(nodes));
        } catch (TooLarge e) {
            nodes.clear();
            return new Flow(gap(body, "cfg_limit"), List.copyOf(nodes));
        }
    }

    private int add(Kind kind, Tree tree, String value, int next) {
        return emit(new Node(kind, span.apply(tree), value, List.of(), next, -1));
    }

    private int emit(Node node) {
        if (nodes.size() >= 4096) throw new TooLarge();
        nodes.add(node);
        return nodes.size() - 1;
    }

    private int gap(Tree t, String why) { return add(Kind.GAP, t, why, -1); }

    private String variable(Tree t) {
        if (t instanceof ParenthesizedTree p) return variable(p.getExpression());
        if (t instanceof TypeCastTree c) return variable(c.getExpression());
        if (!(t instanceof IdentifierTree || t instanceof VariableTree)) return "?";
        TreePath p = TreePath.getPath(method, t);
        Element e = p == null ? null : trees.getElement(p);
        if (e == null) return "?";
        if (e.getKind() == ElementKind.PARAMETER) return e.getSimpleName().toString();
        if (e.getKind() == ElementKind.LOCAL_VARIABLE) {
            var decl = span.apply(trees.getTree(e));
            if (decl != null) return "local@" + decl.start();
        }
        return "?";
    }

    private record Targets(int ret, Function<ReturnTree,Integer> transfer,
                           Function<ThrowTree,Integer> thrown, int stop, int repeat) {}

    private ExpressionTree unwrap(ExpressionTree e) {
        while (e instanceof ParenthesizedTree p) e = p.getExpression();
        return e;
    }

    private TypeMirror type(Tree t) {
        var path = TreePath.getPath(method, t);
        return path == null ? null : trees.getTypeMirror(path);
    }

    private int branch(Tree t, String guard, int yes, int no) {
        return emit(new Node(Kind.BRANCH, span.apply(t), guard, List.of(), yes, no));
    }

    private int condition(ExpressionTree expr, int yes, int no) {
        var e = unwrap(expr);
        if (e == null) return yes;
        if (e instanceof LiteralTree l && l.getValue() instanceof Boolean b) return b ? yes : no;
        if (e instanceof UnaryTree u && u.getKind() == Tree.Kind.LOGICAL_COMPLEMENT)
            return condition(u.getExpression(), no, yes);
        if (e instanceof BinaryTree b) {
            if (b.getKind() == Tree.Kind.CONDITIONAL_AND)
                return condition(b.getLeftOperand(), condition(b.getRightOperand(), yes, no), no);
            if (b.getKind() == Tree.Kind.CONDITIONAL_OR)
                return condition(b.getLeftOperand(), yes, condition(b.getRightOperand(), yes, no));
        }
        if (e instanceof ConditionalExpressionTree c)
            return condition(c.getCondition(), condition(c.getTrueExpression(), yes, no),
                    condition(c.getFalseExpression(), yes, no));
        return eval(e, branch(e, variable(e), yes, no));
    }

    // Build in reverse so receivers and arguments execute in Java evaluation order.
    private int eval(ExpressionTree expr, int next) {
        var e = unwrap(expr);
        if (e == null || e instanceof IdentifierTree || e instanceof LiteralTree) return next;
        if (e instanceof MemberSelectTree m) return eval(m.getExpression(), next);
        if (e instanceof ArrayAccessTree a) return eval(a.getExpression(), eval(a.getIndex(), next));
        if (e instanceof TypeCastTree c) return eval(c.getExpression(), next);
        if (e instanceof InstanceOfTree i) return eval(i.getExpression(), next);
        if (e instanceof UnaryTree u) return eval(u.getExpression(), next);
        if (e instanceof ConditionalExpressionTree c)
            return condition(c.getCondition(), eval(c.getTrueExpression(), next), eval(c.getFalseExpression(), next));
        if (e instanceof BinaryTree b) {
            if (b.getKind() == Tree.Kind.CONDITIONAL_AND || b.getKind() == Tree.Kind.CONDITIONAL_OR)
                return condition(b, next, next);
            return eval(b.getLeftOperand(), eval(b.getRightOperand(), next));
        }
        if (e instanceof MethodInvocationTree call) {
            var receiver = call.getMethodSelect() instanceof MemberSelectTree m ? m.getExpression() : null;
            if (receiver != null && span.apply(receiver).start() == span.apply(call).start()
                    && unwrap(receiver) instanceof MethodInvocationTree)
                return gap(e, "ambiguous_call_offset");
            next = emit(new Node(Kind.CALL, span.apply(call), variable(receiver),
                    call.getArguments().stream().map(this::variable).toList(), next, -1));
            for (var arg : call.getArguments().reversed()) next = eval(arg, next);
            return eval(receiver, next);
        }
        if (e instanceof NewClassTree n && n.getClassBody() == null && n.getArguments().isEmpty()
                && n.getEnclosingExpression() == null) return next;
        return gap(e, "unsupported_" + e.getKind());
    }

    private int bind(Tree statement, Tree target, ExpressionTree rhs, int next) {
        String key = variable(target);
        if (key.equals("?")) {
            var type = type(target);
            if (target instanceof IdentifierTree && type != null && type.getKind().isPrimitive())
                return eval(rhs, next);
            return gap(statement, "field_or_escape");
        }
        rhs = unwrap(rhs);
        if (rhs instanceof ConditionalExpressionTree c)
            return condition(c.getCondition(), bind(statement, target, c.getTrueExpression(), next),
                    bind(statement, target, c.getFalseExpression(), next));
        String source = variable(rhs);
        if (rhs instanceof LiteralTree l && l.getValue() instanceof Boolean b) source = b.toString();
        if (rhs instanceof NewClassTree) source = "fresh@" + span.apply(rhs).start();
        return eval(rhs, emit(new Node(Kind.BIND, span.apply(statement), key, List.of(source), next, -1)));
    }

    private int returning(ReturnTree r, ExpressionTree expr, Targets x) {
        var e = unwrap(expr);
        if (e instanceof ConditionalExpressionTree c)
            return condition(c.getCondition(), returning(r, c.getTrueExpression(), x),
                    returning(r, c.getFalseExpression(), x));
        var result = e == null ? null : type(e);
        boolean escape = e != null && !(e instanceof LiteralTree || e instanceof NewClassTree)
                && (result == null || !result.getKind().isPrimitive());
        return eval(e, add(Kind.RETURN, r, "return", escape ? x.transfer.apply(r) : x.ret));
    }

    private int statements(List<? extends StatementTree> list, int next, Targets x) {
        for (var child : list.reversed()) next = lower(child, next, x);
        return next;
    }

    private int attempt(TryTree t, int next, Targets outer) {
        if (!t.getResources().isEmpty()) return gap(t, "implicit_close");
        var cleanup = new HashMap<Integer,Integer>();
        java.util.function.IntUnaryOperator finish = dest -> dest < 0 ? dest :
                cleanup.computeIfAbsent(dest, d -> lower(t.getFinallyBlock(), d, outer));
        int normal = finish.applyAsInt(next);
        var after = new Targets(finish.applyAsInt(outer.ret),
                r -> finish.applyAsInt(outer.transfer.apply(r)),
                ex -> finish.applyAsInt(outer.thrown.apply(ex)),
                finish.applyAsInt(outer.stop), finish.applyAsInt(outer.repeat));
        var handlers = new LinkedHashMap<CatchTree,Integer>();
        for (var c : t.getCatches()) handlers.put(c, lower(c.getBlock(), normal, after));
        return lower(t.getBlock(), normal, new Targets(after.ret, after.transfer, ex -> {
            for (var c : handlers.entrySet()) {
                var caught = type(c.getKey().getParameter().getType());
                var actual = type(ex.getExpression());
                if (actual == null || caught == null || actual.getKind() != TypeKind.DECLARED
                        || caught.getKind() != TypeKind.DECLARED) return gap(ex, "uncertain_catch");
                if (types.isAssignable(actual, caught)) return c.getValue();
                if (!(ex.getExpression() instanceof NewClassTree) && types.isAssignable(caught, actual))
                    return gap(ex, "uncertain_catch");
            }
            return after.thrown.apply(ex);
        }, after.stop, after.repeat));
    }

    private int selection(SwitchTree sw, int next, Targets x) {
        var inside = new Targets(x.ret, x.transfer, x.thrown, next, x.repeat);
        int fall = next, fallback = next;
        var choices = new LinkedHashMap<CaseTree,Integer>();
        for (var c : sw.getCases().reversed()) {
            if (c.getGuard() != null || c.getLabels().stream().anyMatch(l -> l instanceof PatternCaseLabelTree))
                return gap(sw, "pattern_switch");
            if (c.getStatements() != null) fall = statements(c.getStatements(), fall, inside);
            else if (c.getBody() instanceof StatementTree body) fall = lower(body, next, inside);
            else return gap(c, "unsupported_case");
            if (c.getLabels().stream().anyMatch(l -> l instanceof DefaultCaseLabelTree)) fallback = fall;
            if (!c.getExpressions().isEmpty()) choices.put(c, fall);
        }
        for (var c : choices.entrySet()) fallback = branch(c.getKey(), "?", c.getValue(), fallback);
        return eval(sw.getExpression(), fallback);
    }

    private int loop(StatementTree s, ExpressionTree test, StatementTree body,
                     List<? extends StatementTree> updates, int next, Targets x) {
        int limit = add(Kind.BACK_EDGE, s, s.getKind().name(), -1);
        int repeat = statements(updates, limit, x);
        if (s instanceof DoWhileLoopTree) repeat = condition(test, limit, next);
        int first = lower(body, repeat, new Targets(x.ret, x.transfer, x.thrown, next, repeat));
        int head = s instanceof DoWhileLoopTree ? first : condition(test, first, next);
        nodes.set(limit, new Node(Kind.BACK_EDGE, span.apply(s), s.getKind().name(), List.of(), head, -1));
        return head;
    }

    private int lower(StatementTree s, int next, Targets x) {
        if (s == null || s instanceof EmptyStatementTree) return next;
        if (s instanceof BlockTree b) return statements(b.getStatements(), next, x);
        if (s instanceof TryTree t) return attempt(t, next, x);
        if (s instanceof SwitchTree sw) return selection(sw, next, x);
        if (s instanceof BreakTree b && b.getLabel() == null && x.stop >= 0) return x.stop;
        if (s instanceof ContinueTree c && c.getLabel() == null && x.repeat >= 0) return x.repeat;
        if (s instanceof WhileLoopTree w) return loop(s, w.getCondition(), w.getStatement(), List.of(), next, x);
        if (s instanceof DoWhileLoopTree d) return loop(s, d.getCondition(), d.getStatement(), List.of(), next, x);
        if (s instanceof ForLoopTree f) return statements(f.getInitializer(),
                loop(s, f.getCondition(), f.getStatement(), f.getUpdate(), next, x), x);
        if (s instanceof IfTree b) return condition(b.getCondition(), lower(b.getThenStatement(), next, x),
                lower(b.getElseStatement(), next, x));
        if (s instanceof ReturnTree r) return returning(r, r.getExpression(), x);
        if (s instanceof ThrowTree t) {
            if (!(t.getExpression() instanceof IdentifierTree || t.getExpression() instanceof NewClassTree))
                return gap(s, "unsupported_throw");
            return eval(t.getExpression(), add(Kind.THROW, s, "throw", x.thrown.apply(t)));
        }
        if (s instanceof VariableTree v) return bind(s, v, v.getInitializer(), next);
        if (s instanceof ExpressionStatementTree es) {
            var e = es.getExpression();
            if (e instanceof AssignmentTree a) return bind(s, a.getVariable(), a.getExpression(), next);
            if (e instanceof CompoundAssignmentTree a && a.getVariable() instanceof IdentifierTree) {
                var target = type(a.getVariable());
                if (target != null && target.getKind().isPrimitive() && target.getKind() != TypeKind.BOOLEAN)
                    return eval(a.getExpression(), next);
            }
            return eval(e, next);
        }
        return gap(s, "unsupported_" + s.getKind());
    }
}
