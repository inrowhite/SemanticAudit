package org.semanticaudit;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.cli.Main;
import org.semanticaudit.ir.Facts.*;
import org.semanticaudit.verification.ProtocolVerifier;
import org.semanticaudit.verification.ProtocolVerifier.*;
import static org.junit.jupiter.api.Assertions.*;

class FlowIsolationTest {
    @TempDir Path temp;
    private final ObjectMapper json = new ObjectMapper();
    private String log;

    private String run(String... args) throws Exception {
        var output = new ByteArrayOutputStream();
        var info = new ByteArrayOutputStream();
        Main.run(args, output, new PrintStream(info, true, StandardCharsets.UTF_8));
        log = info.toString(StandardCharsets.UTF_8);
        return output.toString(StandardCharsets.UTF_8);
    }

    private List<JsonNode> verify(Path source) throws Exception {
        String db = temp.resolve("inputs.db").toString();
        var train = Files.writeString(temp.resolve("train.jsonl"), run("train", "fixtures/locks/train", db));
        var model = Files.writeString(temp.resolve("model.json"), run("fit", train.toString())).toString();
        var snapshot = Files.writeString(temp.resolve("test.jsonl"), run("test", source.toString(), db)).toString();
        var cache = Files.createTempDirectory(temp, "proofs").toString();
        var full = run("verify", model, snapshot);
        assertEquals(full, run("verify", model, snapshot, "4096", cache));
        assertTrue(log.contains("cacheHits=0 ") && !log.contains("cacheMisses=0"), log);
        assertEquals(full, run("verify", model, snapshot, "4096", cache));
        assertTrue(log.contains("cacheMisses=0") && !log.contains("cacheHits=0 "), log);
        var findings = new ArrayList<JsonNode>();
        for (var line : full.lines().toList()) findings.add(json.readTree(line));
        return findings;
    }

    private JsonNode find(List<JsonNode> results, String mode, String signature) {
        var hits = results.stream().filter(r -> r.path("mode").asText().equals(mode)
                && r.path("caller").asText().startsWith(signature + "(")).toList();
        assertEquals(1, hits.size(), signature);
        return hits.getFirst();
    }

    @Test void implicitAndExplicitSuperKeepOwnGapsAndPreserveOtherMethods() throws Exception {
        var source = Files.createDirectory(temp.resolve("input"));
        Files.writeString(source.resolve("Demo.java"), """
                import java.util.concurrent.locks.Lock;
                class Demo {
                    Demo(Lock k) { k.lock(); k.unlock(); }
                    void regular(Lock k) { k.lock(); k.unlock(); }
                }
                class Explicit {
                    Explicit(Lock k) { super(); k.lock(); k.unlock(); }
                }
                """);
        Files.writeString(source.resolve("Peer.java"), """
                import java.util.concurrent.locks.Lock;
                class Peer { void regular(Lock k) { k.lock(); k.unlock(); } }
                """);
        var results = verify(source);
        assertEquals(8, results.size());
        var implicit = find(results, "D", "Demo#<init>");
        assertEquals("unknown", implicit.path("status").asText());
        assertEquals("generated_or_missing_span:CALL", implicit.at("/evidence/gaps/0").asText());
        var explicit = find(results, "D", "Explicit#<init>");
        assertEquals("unknown", explicit.path("status").asText());
        assertTrue(explicit.at("/evidence/gaps/0").asText().matches("L[0-9]+ unmodeled_call"));
        for (var caller : List.of("Demo#regular", "Peer#regular")) {
            var normal = find(results, "D", caller);
            assertEquals("satisfied", normal.path("status").asText());
            assertEquals(0, normal.at("/evidence/gaps").size());
            assertEquals("abstained", find(results, "Proposed", caller).path("status").asText());
        }
        // Preserve offsets for the ordinary method while omitting both constructors.
        var ordinary = Files.createDirectory(temp.resolve("ordinary"));
        String text = Files.readString(source.resolve("Demo.java"));
        String constructor = "Demo(Lock k) { k.lock(); k.unlock(); }";
        Files.writeString(ordinary.resolve("Demo.java"), text.substring(0, text.indexOf("class Explicit"))
                .replace(constructor, " ".repeat(constructor.length())));
        var peer = Files.createDirectory(temp.resolve("peer"));
        Files.copy(source.resolve("Peer.java"), peer.resolve("Peer.java"));
        for (var alone : List.of(verify(ordinary), verify(peer))) {
            assertEquals(2, alone.size());
            var row = alone.stream().filter(r -> "D".equals(r.path("mode").asText())).findFirst().orElseThrow();
            String name = row.path("caller").asText().split("\\(")[0];
            assertEquals(row.path("evidence"), find(results, "D", name).path("evidence"));
        }
    }

    @Test void onlyTriggerFreeDirectReturnCanDiscardUnmodeledCallGap() throws Exception {
        var source = Files.createDirectory(temp.resolve("input"));
        Files.writeString(source.resolve("Demo.java"), """
                import java.util.concurrent.locks.Lock;
                class Demo {
                    private void start(Lock k) { k.lock(); }
                    private void end(Lock k) { k.unlock(); }
                    void unrelated(Lock k, boolean b) {
                        if (b) { System.out.println(1); return; }
                        start(k); end(k);
                    }
                    void joins(Lock k, boolean b) {
                        if (b) System.out.println(1);
                        start(k); end(k);
                    }
                    void held(Lock k, boolean b) {
                        start(k);
                        if (b) { System.out.println(1); return; }
                        end(k);
                    }
                    void cleanup(Lock k, boolean b) {
                        try { if (b) { System.out.println(1); return; } }
                        finally { start(k); end(k); }
                    }
                }
                """);
        var results = verify(source);
        assertEquals(8, results.size());
        for (var mode : List.of("D", "Proposed")) {
            var normal = find(results, mode, "Demo#unrelated");
            assertEquals("satisfied", normal.path("status").asText());
            assertEquals(1, normal.at("/evidence/exits").asInt());
            assertEquals(0, normal.at("/evidence/gaps").size());
            for (var method : List.of("joins", "held", "cleanup")) {
                var related = find(results, mode, "Demo#" + method);
                assertEquals("unknown", related.path("status").asText(), method);
                assertTrue(related.at("/evidence/gaps").toString().contains("unmodeled_call"), method);
            }
        }
    }

    @Test void missingNonCallPositionIsNeverInvented() {
        var flow = new Flow(0, List.of(new Node(Kind.BIND, null, "k", List.of("?"), 1, -1),
                new Node(Kind.EXIT, null, "normal", List.of(), -1, -1)));
        var job = new Job(flow, List.of(), List.of(new Event(1, true, -1, null)), 10);
        var proof = new ProtocolVerifier().check(job).getFirst();
        assertEquals("unknown", proof.status());
        assertEquals(List.of("generated_or_missing_span:BIND"), proof.gaps());
        assertTrue(proof.path().isEmpty());
    }
}
