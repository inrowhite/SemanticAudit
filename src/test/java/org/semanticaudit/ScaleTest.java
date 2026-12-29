package org.semanticaudit;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.file.*;
import java.sql.DriverManager;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.cli.Main;
import org.semanticaudit.ir.Facts;
import org.semanticaudit.report.RunReport;
import org.semanticaudit.semantic.*;

import static org.junit.jupiter.api.Assertions.*;

class ScaleTest {
    @TempDir Path temp;
    Path root, db, a, b;
    final ObjectMapper json = new ObjectMapper();
    ByteArrayOutputStream output;
    String log;

    @BeforeEach void prepare() throws Exception {
        root = temp.resolve("modules");
        db = temp.resolve("cache.db");
        a = Files.createDirectories(root.resolve("alpha")).resolve("A.java");
        b = Files.createDirectories(root.resolve("beta")).resolve("B.java");
        Files.writeString(a, "package alpha; public class A { int get(){return 1;} }");
        Files.writeString(b, "package beta; public class B { int set(){return 2;} }");
    }

    byte[] run(String... args) throws Exception {
        output = new ByteArrayOutputStream();
        var errors = new ByteArrayOutputStream();
        Main.run(args,output,new PrintStream(errors));
        log = errors.toString();
        return output.toByteArray();
    }

    byte[] batch(int hits) throws Exception {
        byte[] result = run("batch","test",root.toString(),db.toString());
        assertEquals(hits,json.readTree(log).get("hits").asInt());
        return result;
    }

    @Test void batchEqualsJointAndDownstreamCanReadSnapshot() throws Exception {
        var cold = batch(0);
        assertArrayEquals(cold, batch(2));
        assertArrayEquals(cold, run("test",root.toString(),temp.resolve("joint.db").toString()));
        var train = run("batch","train",root.toString(),db.toString());
        assertEquals(0,json.readTree(log).get("hits").asInt());
        var file = Files.write(temp.resolve("train.jsonl"),train);
        assertTrue(json.readTree(run("fit",file.toString())).has("trainSnapshot"));
    }

    @Test void invalidatesByModuleWhenSourceChangesOrIsAddedAndRemoved() throws Exception {
        byte[] first = batch(0);
        Files.writeString(a, "package alpha; public class A { int get(){return 3;} }");
        var changed = batch(1);
        assertFalse(Arrays.equals(first,changed));
        assertArrayEquals(changed,run("batch","test",root.toString(),"-"));
        var extra = Files.writeString(a.resolveSibling("Second.java"),"package alpha; class Second { A ref; }");
        batch(1);
        Files.delete(extra);
        assertArrayEquals(changed,batch(2));
        Files.delete(b);
        assertEquals(1, new String(batch(1)).lines().count());
    }

    @Test void dependencyComponentsPreserveOrderAndInvalidateTogether() throws Exception {
        var c = Files.createDirectories(root.resolve("charlie")).resolve("C.java");
        Files.writeString(c,"package charlie; public class C { alpha.A a; }");
        var d = Files.createDirectories(root.resolve("delta")).resolve("D.java");
        Files.writeString(d,"package delta; public class D { charlie.C c; }");
        Path config = temp.resolve("deps.json");
        String graph = """
                {"alpha":[],"beta":[],"charlie":["alpha"],"delta":["charlie"]}
                """;
        Files.writeString(config, graph);
        String[] args = {"batch","test",root.toString(),db.toString(),config.toString()};
        var first = run(args);
        assertEquals(2, json.readTree(log).path("groups").asInt());
        assertArrayEquals(first,run(args));
        assertEquals(4,json.readTree(log).path("hits").asInt());
        assertArrayEquals(first,run("test",root.toString(),temp.resolve("joint.db").toString()));
        Files.writeString(a,"package alpha; public class A { int updated; }");
        var changed = run(args);
        assertEquals(1,json.readTree(log).path("hits").asInt());
        assertArrayEquals(changed,run("batch","test",root.toString(),"-",config.toString()));
        Files.writeString(config,graph.replace("\"alpha\":[]","\"alpha\":[\"delta\"]"));
        assertArrayEquals(changed,run(args));
        assertEquals(1,json.readTree(log).path("hits").asInt());
        for (var bad : List.of("{}", graph.replace("delta","unknown"), graph.replace("charlie","beta"),
                graph.replace("[\"alpha\"]","[\"missing\"]"))) {
            Files.writeString(config,bad);
            assertThrows(IOException.class, () -> run(args));
            assertEquals(0,output.size());
        }
    }

    @Test void warmHeaderPreservesCountsAndRejectsNewConflicts() throws Exception {
        Files.writeString(a,"package alpha; public class A { void f(){ synchronized(this){} } }");
        var cold = batch(0);
        var counts = json.readTree(log).get("counts");
        assertArrayEquals(cold,batch(2));
        assertEquals(counts,json.readTree(log).get("counts"));
        assertTrue(json.readTree(log).has("decodeUs"));
        Files.writeString(b,"package alpha; class A {}");
        assertThrows(IOException.class, () -> batch(1));
        assertEquals(0,output.size());
    }

    @Test void failedBatchLeavesNoPartialCache() throws Exception {
        Files.writeString(b,"package beta; class B { Missing ref; }");
        assertThrows(IOException.class, () -> batch(0));
        Files.writeString(b,"package beta; class B {}");
        batch(0);
        batch(2);
    }

    @Test void corruptEntryIsRebuilt() throws Exception {
        var clean = batch(0);
        try (var con = DriverManager.getConnection("jdbc:sqlite:" + db); var sql = con.createStatement()) {
            sql.executeUpdate("UPDATE module_cache SET hash='broken' WHERE id=(SELECT min(id) FROM module_cache)");
        }
        assertArrayEquals(clean,batch(1));
        assertArrayEquals(clean,batch(2));
    }

    @Test void rejectsCrossModuleReferencesAndDuplicatesBeforePublishing() throws Exception {
        Files.writeString(b,"package beta; public class B { alpha.A ref; }");
        assertThrows(IOException.class, () -> batch(0));
        assertEquals(0,output.size());
        Files.writeString(b,"package alpha; class A {}");
        assertThrows(IOException.class, () -> batch(1));
        assertEquals(0,output.size());
        assertThrows(IOException.class, () -> run("batch","test",root.toString(),root.resolve("x.db").toString()));
    }

    @Test void tableIsOptionalPinnedAndRejectsMalformedWeights() throws Exception {
        var path = temp.resolve("words.json");
        for (var bad : List.of("{}", "{\"x\":[0]}", "{\"x\":[1],\"y\":[1,2]}", "{\"x\":[1],\"x\":[2]}")) {
            Files.writeString(path,bad);
            assertThrows(IOException.class, () -> new TableEmbedding(path));
        }
        Files.writeString(path,"{\"red\":[1,0],\"crimson\":[2,0]}");
        var local = new TableEmbedding(path);
        var red = new LocalEmbedding.Input("adjust","red","int",0,List.of());
        var crimson = new LocalEmbedding.Input("adjust","crimson","int",0,List.of());
        assertEquals(local.normalized(red),local.normalized(crimson));
        var train = Files.write(temp.resolve("train"),run("train","fixtures/roles/train",db.toString()));
        var test = Files.write(temp.resolve("test"),run("test","fixtures/roles/test",db.toString()));
        var model = Files.write(temp.resolve("model"),run("business-fit",train.toString(),path.toString()));
        assertTrue(json.readTree(run("business-evaluate",model.toString(),test.toString(),path.toString())).has("roles"));
        Files.writeString(path,"{\"red\":[0,1]}");
        assertThrows(IllegalArgumentException.class, () -> run("business-evaluate",model.toString(),test.toString(),path.toString()));
    }

    @Test void reportKeepsComparisonsSeparateAndRejectsDuplicates() throws Exception {
        Path file = temp.resolve("paths.jsonl");
        String row = "{\"version\":1,\"mode\":\"D\",\"status\":\"unknown\",\"evidence\":null}\n";
        Files.writeString(file,row+row.replace("\"D\"","\"Proposed\""));
        var stats = RunReport.read(file);
        assertEquals(Facts.digest(Files.readAllBytes(file)),stats.sha256());
        assertEquals(1,stats.counts().get("D").get("unknown"));
        assertEquals(1,stats.counts().get("Proposed").get("unknown"));
        assertThrows(IOException.class, () -> run("report",file.toString(),file.toString()));
        Files.writeString(file,"{}");
        assertThrows(IOException.class, () -> RunReport.read(file));
    }
}
