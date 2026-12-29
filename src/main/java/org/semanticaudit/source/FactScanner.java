package org.semanticaudit.source;

import com.sun.source.tree.*;
import com.sun.source.util.*;
import java.util.*;
import javax.lang.model.element.*;
import javax.lang.model.type.*;
import javax.tools.*;
import org.semanticaudit.ir.Facts.*;

final class FactScanner extends TreePathScanner<Void, Void> {
    private final JavacTask task;
    private final Trees trees;
    private final CompilationUnitTree unit;
    private final String path;
    private final List<Diagnostic<? extends JavaFileObject>> errors;
    private final List<Type> types = new ArrayList<>();
    private final List<Method> methods = new ArrayList<>();
    private final List<Call> calls = new ArrayList<>();
    private String owner;
    private String caller;

    FactScanner(JavacTask task, CompilationUnitTree unit, String path,
                List<Diagnostic<? extends JavaFileObject>> errors) {
        this.task = task;
        this.trees = Trees.instance(task);
        this.unit = unit;
        this.path = path;
        this.errors = errors;
    }

    Unit collect(String digest) {
        scan(unit, null);
        return new Unit(path, digest, Objects.toString(unit.getPackageName(), ""), types, methods, calls,
                errors.stream().map(d -> new Problem(d.getCode(), d.getLineNumber(), d.getColumnNumber())).toList());
    }

    private Span span(Tree tree) {
        if (tree == null) return null;
        var positions = trees.getSourcePositions();
        long start = positions.getStartPosition(unit, tree);
        long end = positions.getEndPosition(unit, tree);
        if (start < 0 || end < start) return null; // javac inserts implicit constructors
        return new Span(start, end, unit.getLineMap().getLineNumber(start),
                unit.getLineMap().getColumnNumber(start));
    }

    private String binary(TypeElement e) {
        return task.getElements().getBinaryName(e).toString();
    }

    private String descriptor(TypeMirror type) {
        TypeMirror t = task.getTypes().erasure(type);
        return switch (t.getKind()) {
            case VOID -> "V";
            case BOOLEAN -> "Z";
            case BYTE -> "B";
            case SHORT -> "S";
            case INT -> "I";
            case LONG -> "J";
            case FLOAT -> "F";
            case DOUBLE -> "D";
            case CHAR -> "C";
            case ARRAY -> "[" + descriptor(((ArrayType) t).getComponentType());
            case DECLARED -> "L" + binary((TypeElement) ((DeclaredType) t).asElement()).replace('.', '/') + ";";
            default -> "?";
        };
    }

    private String symbol() {
        if (!(trees.getElement(getCurrentPath()) instanceof ExecutableElement e)
                || !(e.getEnclosingElement() instanceof TypeElement type)) return null;
        var id = new StringBuilder(binary(type)).append('#').append(e.getSimpleName()).append('(');
        for (var p : e.getParameters()) id.append(descriptor(p.asType()));
        id.append(')').append(descriptor(e.getReturnType()));
        return id.indexOf("?") < 0 ? id.toString() : null;
    }

    private static List<String> annotations(ModifiersTree m) {
        return m.getAnnotations().stream().map(Object::toString).toList();
    }

    @Override public Void visitClass(ClassTree tree, Void unused) {
        var oldOwner = owner;
        var oldCaller = caller;
        caller = null;
        owner = trees.getElement(getCurrentPath()) instanceof TypeElement t ? binary(t) : path + "@" + span(tree);
        types.add(new Type(owner, tree.getKind().name(), annotations(tree.getModifiers()), span(tree)));
        super.visitClass(tree, unused);
        owner = oldOwner;
        caller = oldCaller;
        return null;
    }

    // Only summarize an unconditional, non-overridable call on a formal parameter.
    private Integer delegateSlot(MethodTree method) {
        var body = method.getBody();
        var flags = method.getModifiers().getFlags();
        if (body == null || Collections.disjoint(flags, Set.of(Modifier.PRIVATE, Modifier.FINAL, Modifier.STATIC))
                || body.getStatements().size() != 1
                || !(body.getStatements().getFirst() instanceof ExpressionStatementTree statement)
                || !(statement.getExpression() instanceof MethodInvocationTree call)
                || !call.getArguments().isEmpty()
                || !(call.getMethodSelect() instanceof MemberSelectTree select)
                || !(select.getExpression() instanceof IdentifierTree receiver)) return null;
        for (int i = 0; i < method.getParameters().size(); i++) {
            if (method.getParameters().get(i).getName().contentEquals(receiver.getName())) return i;
        }
        return null;
    }

    private boolean forwarding(MethodTree method) {
        var body = method.getBody();
        if (body == null || body.getStatements().size() != 1 ||
                Collections.disjoint(method.getModifiers().getFlags(),
                        Set.of(Modifier.PRIVATE, Modifier.FINAL, Modifier.STATIC))) return false;
        return body.getStatements().getFirst() instanceof ExpressionStatementTree s
                && s.getExpression() instanceof MethodInvocationTree call
                && !call.getArguments().isEmpty()
                && call.getArguments().stream().allMatch(a -> a instanceof IdentifierTree)
                && (call.getMethodSelect() instanceof IdentifierTree ||
                    call.getMethodSelect() instanceof MemberSelectTree m && m.getExpression().toString().equals("this"));
    }

    @Override public Void visitMethod(MethodTree tree, Void unused) {
        Span range = span(tree);
        if (range == null) return null;
        String previous = caller;
        caller = Objects.requireNonNullElse(symbol(), path + "@" + range.start());
        var params = tree.getParameters().stream().map(p -> new Parameter(p.getName().toString(),
                Objects.toString(p.getType(), "?"), annotations(p.getModifiers()))).toList();
        methods.add(new Method(caller, owner, tree.getName().toString(), params,
                Objects.toString(tree.getReturnType(), "void"), annotations(tree.getModifiers()),
                trees.getDocComment(getCurrentPath()), range, span(tree.getBody()), delegateSlot(tree),
                forwarding(tree), new FlowBuilder(task.getTypes(), this::span, trees, getCurrentPath()).build(tree.getBody()),
                MutationExtractor.extract(tree, trees, getCurrentPath(), this::binary),
                MutationExtractor.returnedField(tree, trees, getCurrentPath(), this::binary)));
        scan(tree.getBody(), unused);
        caller = previous;
        return null;
    }

    @Override public Void visitMethodInvocation(MethodInvocationTree tree, Void unused) {
        Span range = span(tree);
        if (caller != null && range != null) {
            boolean failed = errors.stream().anyMatch(d -> d.getPosition() >= range.start()
                    && d.getPosition() < range.end());
            String target = failed ? null : symbol();
            calls.add(new Call(caller, tree.getMethodSelect().toString(), target,
                    failed ? "compiler_error" : target == null ? "unresolved" : "resolved",
                    tree.getArguments().stream().map(this::span).toList(), range));
        }
        return super.visitMethodInvocation(tree, unused);
    }
}
