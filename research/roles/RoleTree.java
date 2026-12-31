import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import javax.tools.ToolProvider;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Print normalized tree digest and operation node sequences. No analysis or execution. */
public final class RoleTree {
    static String shape(Tree root) {
        var out = new StringBuilder();
        new TreeScanner<Void, Void>() {
            @Override public Void scan(Tree node, Void arg) {
                if (node == null) return null;
                out.append('(').append(node.getKind());
                if (node instanceof LiteralTree l) out.append(':').append(l.getValue());
                if (node instanceof PrimitiveTypeTree t) out.append(':').append(t.getPrimitiveTypeKind());
                super.scan(node, arg);
                out.append(')');
                return null;
            }
        }.scan(root, null);
        return out.toString();
    }

    public static void main(String[] args) throws Exception {
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var manager = compiler.getStandardFileManager(null, Locale.ROOT, StandardCharsets.UTF_8)) {
            var task = (JavacTask) compiler.getTask(null, manager, null,
                    List.of("-proc:none", "--release", "17"), null, manager.getJavaFileObjects(args));
            for (var unit : task.parse()) {
                var cls = (ClassTree) unit.getTypeDecls().getFirst();
                var hash = MessageDigest.getInstance("SHA-256").digest(shape(unit).getBytes(StandardCharsets.UTF_8));
                System.out.println(cls.getSimpleName() + " * " + HexFormat.of().formatHex(hash));
                for (var member : cls.getMembers()) {
                    if (member instanceof MethodTree m && m.getParameters().isEmpty()) {
                        String nodes = shape(m.getBody()).replaceAll("[():]+", " ").trim();
                        System.out.println(cls.getSimpleName() + " " + m.getName() + " " + nodes);
                    }
                }
            }
        }
    }
}
