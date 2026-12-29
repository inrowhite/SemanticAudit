package org.semanticaudit;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.ir.Facts.*;
import org.semanticaudit.source.JavacFrontend;
import static org.junit.jupiter.api.Assertions.*;

class ExpressionFlowTest {
    @TempDir Path dir;

    private List<String> trace(String method, boolean flag) throws Exception {
        String source = """
                class Example {
                    int left() { return 1; }
                    int right() { return 2; }
                    int sum(int a, int b) { return a+b; }
                    void clean() {}
                """ + method + "}";
        Files.writeString(dir.resolve("Example.java"), source);
        var unit = new JavacFrontend().parse(dir).getFirst();
        assertTrue(unit.problems().isEmpty());
        Flow flow = unit.methods().stream().filter(m -> m.name().equals("run")).findFirst().orElseThrow().flow();
        var calls = new HashMap<Long,String>();
        unit.calls().forEach(c -> calls.put(c.span().start(), c.select()));
        var result = new ArrayList<String>();
        int pc = flow.entry();
        while (pc >= 0) {
            Node n = flow.nodes().get(pc);
            assertTrue(result.size() < 32);
            result.add(n.kind() == Kind.CALL ? calls.get(n.span().start()) : n.kind() + "/" + n.value());
            pc = n.kind() == Kind.BRANCH && !flag ? n.otherwise() : n.next();
        }
        return result;
    }

    @Test void conditionalReturnEvaluatesArgumentsBeforeCallAndCleanup() throws Exception {
        var method = """
                int run(boolean flag) {
                    try { return flag ? 1 + sum(left(), right()) : right(); }
                    finally { clean(); }
                }
                """;
        assertEquals(List.of("BRANCH/flag","left","right","sum","RETURN/return","clean","EXIT/return"),
                trace(method,true));
        assertEquals(List.of("BRANCH/flag","right","RETURN/return","clean","EXIT/return"), trace(method,false));
    }

    @Test void referenceTransferWaitsForFinallyAndCanBeOverridden() throws Exception {
        String method = "Object run(Object a) { try { return a; } finally { clean(); } }";
        assertEquals(List.of("RETURN/return","clean","GAP/possible_ownership_transfer"),trace(method,false));
        assertEquals(List.of("RETURN/return","clean","RETURN/return","EXIT/return"),
                trace(method.replace("clean();","clean(); return null;"),false));
    }

    @Test void ambiguousCatchAndSharedCallOffsetsRemainUncertain() throws Exception {
        assertEquals(List.of("THROW/throw","GAP/uncertain_catch"),
                trace("void run(RuntimeException e) { try { throw e; } catch (IllegalArgumentException x) {} }",false));
        assertEquals(List.of("GAP/ambiguous_call_offset"),
                trace("int run(String a) { return a.trim().length(); }",true));
    }
}
