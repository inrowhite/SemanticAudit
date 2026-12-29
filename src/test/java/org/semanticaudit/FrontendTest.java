package org.semanticaudit;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.cli.Main;
import org.semanticaudit.source.JavacFrontend;
import org.semanticaudit.storage.SnapshotStore;
import static org.junit.jupiter.api.Assertions.*;

class FrontendTest {
    @TempDir Path temp;
    private final JavacFrontend frontend = new JavacFrontend();

    @Test void mapsTrainingCallersAndHeldOutSites() throws Exception {
        Path root = Path.of("fixtures/locks");
        var train = frontend.parse(root.resolve("train")).get(0);
        assertTrue(train.problems().isEmpty());
        assertEquals(List.of("add", "take", "read", "reset"), train.calls().stream()
                .filter(c -> Set.of("reserve","enter").contains(c.select()))
                .map(c -> c.caller().split("#")[1].split("\\(")[0]).toList());

        var test = frontend.parse(root.resolve("test")).get(0);
        assertTrue(test.problems().isEmpty());
        String code = Files.readString(root.resolve("test").resolve(test.path()));
        var actual = test.calls().stream().filter(c -> Set.of("pin","claim").contains(c.select()))
                .map(c -> {
                    assertEquals("sample.Counter#" + c.select() + "(Ljava/util/concurrent/locks/Lock;)V", c.target());
                    var span = c.span();
                    return c.caller().split("#")[1].split("\\(")[0] + "," + span.line() + ","
                            + code.substring((int) span.start(), (int) span.end());
                }).toList();
        var expected = Files.readAllLines(root.resolve("oracle/sites.csv")).stream().skip(1)
                .map(s -> String.join(",", Arrays.copyOf(s.split(","), 3))).toList();
        assertEquals(7, expected.size());
        assertEquals(expected, actual);
    }

    @Test void resolvesOverloadsWithoutRunningInitializers() throws Exception {
        Files.writeString(temp.resolve("A.java"), """
                package p;
                interface Contract { void accept(int i); }
                class A {
                    static { if (true) throw new AssertionError(); }
                    void emit(int i) {}
                    void emit(String s) {}
                    /** docs */
                    @Deprecated void use() { emit(1); emit("a"); }
                }
                """);
        var u = frontend.parse(temp).get(0);
        assertEquals("INTERFACE", u.types().get(0).kind());
        assertEquals(List.of("p.A#emit(I)V", "p.A#emit(Ljava/lang/String;)V"),
                u.calls().stream().map(c -> c.target()).toList());
        var method = u.methods().stream().filter(m -> m.name().equals("use")).findFirst().orElseThrow();
        assertEquals(List.of("@Deprecated"), method.annotations());
        assertEquals("docs", method.doc().trim());
        assertFalse(Files.exists(temp.resolve("A.class")));
    }

    @Test void preservesUnresolvedCallsAndSyntaxDiagnostics() throws Exception {
        Files.writeString(temp.resolve("Broken.java"), "class Broken { void f(){ int i = ; } }");
        Files.writeString(temp.resolve("Missing.java"), "class Missing { void g(Unknown x){ x.run(); } }");
        var files = frontend.parse(temp);
        assertEquals(2, files.size());
        assertTrue(files.stream().allMatch(u -> !u.problems().isEmpty()));
        var call = files.get(1).calls().get(0);
        assertNull(call.target());
        assertNotEquals("resolved", call.resolution());
    }

    @Test void separatesSplitsAndReplaysSnapshots() throws Exception {
        Path db = temp.resolve("facts.db");
        String first = run("train", db);
        assertEquals(first, run("train", db));
        assertNotEquals(first, run("test", db));
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + db);
             var s = c.createStatement()) {
            assertEquals(2, s.executeQuery("SELECT count(*) FROM snapshot").getInt(1));
            assertEquals(18, s.executeQuery("SELECT count(*) FROM method").getInt(1));
            assertEquals(4, s.executeQuery("SELECT count(*) FROM call WHERE target LIKE '%#lock()V'").getInt(1));
            s.execute("PRAGMA user_version=99");
        }
        assertThrows(SQLException.class, () -> run("train", db));
    }

    private String run(String split, Path db) throws Exception {
        var out = new ByteArrayOutputStream();
        Main.run(new String[]{split,"fixtures/locks/" + split,db.toString()}, out, System.err);
        String result = out.toString(StandardCharsets.UTF_8);
        assertEquals(1, result.lines().count());
        assertFalse(result.contains("oracle"));
        return result;
    }

    @Test void rollbackLeavesNoPartialSnapshot() throws Exception {
        Path db = temp.resolve("rollback.db");
        var store = new SnapshotStore();
        store.save(db, "good", "train", List.of("{\"path\":\"a\"}"));
        assertThrows(SQLException.class, () -> store.save(db, "bad", "test",
                List.of("{\"path\":\"b\"}", "invalid")));
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + db);
             var s = c.createStatement()) {
            assertEquals(1, s.executeQuery("SELECT count(*) FROM snapshot").getInt(1));
            assertEquals(1, s.executeQuery("SELECT count(*) FROM file").getInt(1));
        }
    }

    @Test void refusesDatabaseInsideInput() {
        assertThrows(IOException.class, () -> Main.run(new String[]{"train", temp.toString(),
                temp.resolve("bad.db").toString()}, System.out, System.err));
    }

    @Test void invalidEncodingDoesNotDiscardOtherFiles() throws Exception {
        Files.write(temp.resolve("Bad.java"), new byte[]{(byte) 0xff});
        Files.writeString(temp.resolve("Good.java"), "class Good { void ok() {} }");
        var files = frontend.parse(temp);
        assertEquals("invalid_utf8", files.get(0).problems().get(0).code());
        assertEquals("Good#ok()V", files.get(1).methods().get(0).id());
    }

    @Test void ambiguousOverloadHasNoGuessedTarget() throws Exception {
        Files.writeString(temp.resolve("A.java"), """
                class A {
                    void f(String s) {}
                    void f(Integer i) {}
                    void g() { f(null); }
                }
                """);
        var u = frontend.parse(temp).get(0);
        assertFalse(u.problems().isEmpty());
        assertNull(u.calls().get(0).target());
    }
}
