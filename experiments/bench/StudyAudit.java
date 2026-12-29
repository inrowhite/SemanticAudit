import com.sun.source.tree.*;
import com.sun.source.util.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import javax.tools.*;

/** Label-free, parse-only structural census for the three explicit single-class study inputs. */
public final class StudyAudit {
    private static String shape(BlockTree body) throws Exception {
        StringBuilder kinds = new StringBuilder();
        new TreeScanner<Void,Void>() {
            @Override public Void scan(Tree tree,Void unused) {
                if (tree == null) { kinds.append('-'); return null; }
                kinds.append('(').append(tree.getKind());
                super.scan(tree,unused);
                kinds.append(')');
                return null;
            }
        }.scan(body,null);
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(kinds.toString().getBytes(StandardCharsets.UTF_8)));
    }

    public static void main(String[] args) throws Exception {
        if (args.length!=1) throw new IllegalArgumentException("Expected study root");
        Path root = Path.of(args[0]);
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        System.out.println("split,method,shape,projection");
        for (String split : List.of("train","dev","test")) {
            var diagnostic = new DiagnosticCollector<JavaFileObject>();
            try(var fm=javac.getStandardFileManager(diagnostic,Locale.ROOT,StandardCharsets.UTF_8)) {
                Path src=root.resolve(split).resolve("Dispatch.java");
                var task=(JavacTask)javac.getTask(null,fm,diagnostic,List.of("-proc:none","-implicit:none"),
                        null,fm.getJavaFileObjects(src));
                var unit=task.parse().iterator().next();
                if (!diagnostic.getDiagnostics().isEmpty() || unit.getTypeDecls().size()!=1
                        || !unit.getPackageName().toString().equals("study")
                        || !(unit.getTypeDecls().getFirst() instanceof ClassTree owner)
                        || !owner.getSimpleName().contentEquals("Dispatch"))
                    throw new IllegalStateException("Unexpected study structure: "+split);
                var names=new HashSet<String>();
                for(var member:owner.getMembers()) {
                    if(member instanceof VariableTree) continue;
                    if(!(member instanceof MethodTree method) || method.getBody()==null
                            || !names.add(method.getName().toString()))
                        throw new IllegalStateException("Expected unique concrete methods: "+split);
                    var statements=method.getBody().getStatements();
                    boolean projection=method.getParameters().isEmpty() && statements.size()==1
                            && statements.getFirst() instanceof ReturnTree r
                            && (r.getExpression() instanceof IdentifierTree ||
                            r.getExpression() instanceof MemberSelectTree m && m.getExpression().toString().equals("this"));
                    System.out.printf("%s,%s,%s,%b%n",split,method.getName(),shape(method.getBody()),projection);
                }
            }
        }
    }
}
