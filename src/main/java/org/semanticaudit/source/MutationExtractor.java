package org.semanticaudit.source;

import com.sun.source.tree.*;
import com.sun.source.util.*;
import java.util.*;
import java.util.function.Function;
import javax.lang.model.element.*;
import javax.lang.model.type.TypeKind;
import org.semanticaudit.ir.Facts.Mutation;

// Describe one observable write without interpreting field names or prescribing a partner.
final class MutationExtractor {
    static Mutation extract(MethodTree method, Trees trees, TreePath path, Function<TypeElement,String> binary) {
        var body = method.getBody();
        if (body == null || body.getStatements().size() != 1
                || Collections.disjoint(method.getModifiers().getFlags(), Set.of(Modifier.FINAL, Modifier.PRIVATE, Modifier.STATIC))
                || !(body.getStatements().getFirst() instanceof ExpressionStatementTree stmt)) return null;
        var expression = stmt.getExpression();
        ExpressionTree lhs;
        int sign;
        if (expression instanceof UnaryTree unary) {
            lhs = unary.getExpression();
            sign = switch (unary.getKind()) {
                case POSTFIX_INCREMENT, PREFIX_INCREMENT -> 1;
                case POSTFIX_DECREMENT, PREFIX_DECREMENT -> -1;
                default -> 0;
            };
        } else if (expression instanceof CompoundAssignmentTree a && one(a.getExpression())) {
            lhs = a.getVariable();
            sign = switch (a.getKind()) {
                case PLUS_ASSIGNMENT -> 1;
                case MINUS_ASSIGNMENT -> -1;
                default -> 0;
            };
        } else if (expression instanceof AssignmentTree a && a.getExpression() instanceof BinaryTree b
                && one(b.getRightOperand()) && a.getVariable().toString().equals(b.getLeftOperand().toString())) {
            lhs = a.getVariable();
            sign = switch (b.getKind()) {
                case PLUS -> 1;
                case MINUS -> -1;
                default -> 0;
            };
        } else return null;
        if (sign == 0 || !(lhs instanceof MemberSelectTree member)
                || !(member.getExpression() instanceof IdentifierTree receiver)) return null;
        var field = trees.getElement(TreePath.getPath(path, lhs));
        String id = key(field, binary);
        if (id == null || !Set.of(TypeKind.INT, TypeKind.LONG).contains(field.asType().getKind())) return null;
        for (int i = 0; i < method.getParameters().size(); i++) {
            if (method.getParameters().get(i).getName().contentEquals(receiver.getName()))
                return new Mutation(i, member.getIdentifier().toString(), sign, id, field.asType().toString());
        }
        return null;
    }

    private static boolean one(ExpressionTree tree) {
        return tree instanceof LiteralTree literal && Integer.valueOf(1).equals(literal.getValue());
    }

    // Use the declaring type, never the receiver's spelling or the enclosing method's owner.
    private static String key(Element field, Function<TypeElement,String> binary) {
        if (field == null || field.getKind() != ElementKind.FIELD || field.getModifiers().contains(Modifier.STATIC)
                || !(field.getEnclosingElement() instanceof TypeElement owner)
                || owner.asType().getKind() != TypeKind.DECLARED) return null;
        String id = binary.apply(owner);
        return id.isEmpty() ? null : id + "#" + field.getSimpleName();
    }

    // Limit read evidence to pure projections. Never use neighboring protocol calls.
    static String returnedField(MethodTree method, Trees trees, TreePath path, Function<TypeElement,String> binary) {
        var body = method.getBody();
        if (body == null || body.getStatements().size() != 1
                || !(body.getStatements().getFirst() instanceof ReturnTree r)) return null;
        var expr = r.getExpression();
        if (!(expr instanceof IdentifierTree || expr instanceof MemberSelectTree m
                && m.getExpression() instanceof IdentifierTree)) return null;
        return key(trees.getElement(TreePath.getPath(path, expr)), binary);
    }
}
