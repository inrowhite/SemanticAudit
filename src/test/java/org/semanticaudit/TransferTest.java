package org.semanticaudit;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.analysis.BusinessProtocol;
import org.semanticaudit.cli.Main;
import org.semanticaudit.semantic.FieldEmbedding;
import org.semanticaudit.source.JavacFrontend;
import static org.junit.jupiter.api.Assertions.*;

class TransferTest {
    @TempDir Path dir;
    private final ObjectMapper json = new ObjectMapper();
    private static final String API = """
            class Meter {
                int level;
                int getStockLevel(){return level;}
                static void raise(Meter m){m.level++;}
                static void lower(Meter m){m.level--;}
                static void rare(Meter m){m.level++;}
            """;

    private Path source(String part, String body) throws IOException {
        Path root = Files.createDirectory(dir.resolve(part));
        Files.writeString(root.resolve("Meter.java"), API + body + "}");
        return root;
    }

    private byte[] run(String... args) throws Exception {
        var output = new ByteArrayOutputStream();
        Main.run(args,output,System.err);
        return output.toByteArray();
    }

    private Path snapshot(String split, Path root) throws Exception {
        return Files.write(dir.resolve(root.getFileName()+".jsonl"),
                run(split,root.toString(),dir.resolve("facts.db").toString()));
    }

    @Test void forwardsReadEvidenceAndReceiverWithoutCountingInternalCalls() throws Exception {
        var root = source("nested","""
                static void relay(Meter a,Meter b){raise(b);}
                static void via(Meter a,Meter b){relay(b,a);}
                static void recurse(Meter a){recurse(a);}
                void work(Meter a,Meter b){via(a,b);lower(a);}
                """);
        var engine = new BusinessProtocol(new JavacFrontend().parse(root),new FieldEmbedding(),true);
        var via = engine.corpus().operations().values().stream()
                .filter(op -> op.name().equals("via")).findFirst().orElseThrow();
        assertEquals(0,via.slot());
        assertEquals(2,via.chain().size());
        assertEquals(2,engine.corpus().sites().size());
        assertFalse(engine.corpus().operations().values().stream().anyMatch(op -> op.name().equals("recurse")));
        var model = engine.fit(BusinessProtocol.Group.ENHANCED);
        var role = engine.predictRoles(model).stream().filter(r -> r.id().equals(via.id())).findFirst().orElseThrow();
        assertEquals(List.of("getStockLevel"), role.input().readers());
    }

    @Test void frozenTransferSeparatesFrequencyFromCoverageAndOrder() throws Exception {
        String callers = """
                void first(Meter x){raise(x);lower(x);}
                void second(Meter x){raise(x);lower(x);}
                void third(Meter x){raise(x);lower(x);}
                void fourth(Meter x){rare(x);lower(x);}
                """;
        var train = snapshot("train", source("learn",callers));
        var model = Files.write(dir.resolve("model.json"),run("transfer-fit",train.toString()));
        var test = snapshot("test",source("hold","void check(Meter x){lower(x);rare(x);}"));
        var bytes = run("transfer-evaluate",model.toString(),test.toString());
        assertArrayEquals(bytes,run("transfer-evaluate",model.toString(),test.toString()));
        var result = new HashMap<String,String>();
        for (var site : json.readTree(bytes).path("sites")) {
            if (!site.path("target").asText().contains("#rare(")) continue;
            assertEquals(1,site.path("frequency").asInt());
            result.put(site.path("group").asText(),site.path("status").asText());
        }
        assertEquals(10,result.size());
        assertEquals("witnessed_deviation",result.get("D"));
        assertEquals("no_rule",result.get("A"));
        assertEquals("cooccurs",result.get("C"));
        assertEquals("cooccurs",result.get("NO_VERIFY"));
        assertEquals("witnessed_deviation",result.get("Proposed"));
        assertEquals("abstained",result.get("NO_DIRECTION"));
        assertThrows(IOException.class, () -> run("transfer-fit",test.toString()));
        var clone = snapshot("test",source("duplicate",callers));
        assertThrows(IllegalArgumentException.class, () -> run("transfer-evaluate",model.toString(),clone.toString()));
    }
}
