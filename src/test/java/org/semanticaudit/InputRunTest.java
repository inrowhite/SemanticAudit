package org.semanticaudit;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.cli.Main;
import static org.junit.jupiter.api.Assertions.*;

class InputRunTest {
    @TempDir Path dir;
    final ObjectMapper json = new ObjectMapper();
    final PrintStream err = new PrintStream(OutputStream.nullOutputStream());

    byte[] run(String... args) throws Exception {
        var out = new ByteArrayOutputStream();
        Main.run(args, out, err);
        return out.toByteArray();
    }

    @Test void rejectBeforeParsingOrOpeningDatabase() throws Exception {
        for (String name : List.of("train/m", "test/m", "oRaCle/m", "dev/m"))
            Files.writeString(Files.createDirectories(dir.resolve("samples/" + name)).resolve("Empty.java"), "class Empty {}");
        for (String path : List.of("samples","samples/oRaCle","samples/oRaCle/m","samples/test","samples/dev")) {
            Path db = dir.resolve("bad.db");
            String source = dir.resolve(path).toString();
            assertThrows(IOException.class, () -> run("train", source, db.toString()));
            assertThrows(IOException.class, () -> run("batch","train",source, db.toString()));
            assertFalse(Files.exists(db));
        }
        for (String part : List.of("dev", "test")) Files.createDirectories(dir.resolve("mixed/" + part));
        Files.writeString(dir.resolve("mixed/dev/Only.java"), "class Only {}");
        assertThrows(IOException.class, () -> run("test",dir.resolve("mixed").toString(),dir.resolve("bad.db").toString()));
        for (String module : List.of("one","two"))
            Files.writeString(Files.createDirectories(dir.resolve("modules/"+module)).resolve("X.java"), "class "+module+" {}");
        var source = dir.resolve("modules").toString();
        assertArrayEquals(run("train",source,dir.resolve("ok.db").toString()), run("batch","train",source,"-"));
    }

    @Test void workingDirectoryCannotHideSplit() throws Exception {
        Path src = Files.createDirectories(dir.resolve("dev/repo/fixtures/trial/test"));
        Files.writeString(src.resolve("A.java"),"class A {}");
        assertTrue(run("test",src.toString(),dir.resolve("valid.db").toString()).length > 0);
        String cp = Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        String jackson = Path.of(ObjectMapper.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        var p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",cp + File.pathSeparator + jackson,Main.class.getName(),"train",".","../bad.db")
                .directory(src.toFile()).redirectErrorStream(true).start();
        String diagnostic = new String(p.getInputStream().readAllBytes());
        assertNotEquals(0,p.waitFor());
        assertTrue(diagnostic.contains("split mismatch"),diagnostic);
        assertFalse(Files.exists(src.resolve("../bad.db")));
    }

    @Test void noSitesUnresolvedPartialAndActualInterruptedOutput() throws Exception {
        var training = Files.write(dir.resolve("train.jsonl"),run("train","fixtures/locks/train",dir.resolve("f.db").toString()));
        var model = Files.write(dir.resolve("model"),run("fit",training.toString()));
        Path src = Files.createDirectory(dir.resolve("cases"));
        Path input = dir.resolve("test.jsonl");
        for (var state : List.of("no_applicable_sites","all_unresolved","partial","interrupted","printer")) {
            if (state.equals("no_applicable_sites")) Files.writeString(src.resolve("A.java"),"class A {}");
            if (state.equals("all_unresolved"))
                Files.writeString(src.resolve("B.java"),"class B { void f(Missing m){m.lock();m.unlock();} }");
            if (state.equals("partial"))
                Files.writeString(src.resolve("C.java"),"class C { void f(java.util.concurrent.locks.Lock k){k.lock();k.unlock();} }");
            Files.write(input,run("test",src.toString(),dir.resolve("f.db").toString()));
            var summary = dir.resolve(state+".json");
            String[] args = {"verify",model.toString(),input.toString(),"--summary",summary.toString()};
            if (state.equals("interrupted") || state.equals("printer")) {
                var sink = new OutputStream() {
                    boolean second;
                    public void write(int b) throws IOException {
                        if (second) throw new IOException("controlled interruption");
                        second = b == '\n';
                    }
                };
                OutputStream output = state.equals("printer") ? new PrintStream(sink) : sink;
                assertThrows(IOException.class, () -> Main.run(args, output, err));
                var s = json.readTree(summary.toFile());
                assertEquals("failed",s.get("execution").asText());
                assertEquals("output",s.get("failureStage").asText());
                assertEquals(1,s.get("emitted").asInt());
                continue;
            }
            var output = run(args);
            var s = json.readTree(summary.toFile());
            assertEquals("completed",s.get("execution").asText());
            assertEquals(state,s.get("coverage").asText());
            assertEquals(state.equals("partial") ? 1 : 0,s.get("sites").asInt());
            assertEquals(state.equals("no_applicable_sites") ? 0 : 2,s.get("unresolvedCalls").asInt());
            assertEquals(s.get("sites").asInt()*2,new String(output).lines().count());
            assertThrows(FileAlreadyExistsException.class, () -> run(args));
        }
        var old = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(model.toFile());
        json.writeValue(model.toFile(), old.put("ir",7));
        assertThrows(IOException.class, () -> run("verify",model.toString(),input.toString()));
    }
}
