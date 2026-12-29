package org.semanticaudit;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.cli.Main;
import static org.junit.jupiter.api.Assertions.*;

class ProtocolTest {
    @TempDir Path dir;
    private final ObjectMapper json = new ObjectMapper();
    private String stats;
    private String model;
    private String test;

    private String cli(String... args) throws Exception {
        var output = new ByteArrayOutputStream();
        var log = new ByteArrayOutputStream();
        Main.run(args, output, new PrintStream(log));
        stats = log.toString(StandardCharsets.UTF_8);
        return output.toString(StandardCharsets.UTF_8);
    }

    private String snapshot(String split, String root) throws Exception {
        return Files.writeString(dir.resolve(split + ".jsonl"),
                cli(split, root, dir.resolve("p3.db").toString())).toString();
    }

    private void fit(String root) throws Exception {
        model = Files.writeString(dir.resolve("model.json"), cli("fit", snapshot("train", root))).toString();
    }

    @BeforeEach void setup() throws Exception {
        fit("fixtures/locks/train");
        test = snapshot("test", "fixtures/locks/test");
    }

    private List<JsonNode> rows(String output) throws Exception {
        var result = new ArrayList<JsonNode>();
        for (String line : output.lines().toList()) result.add(json.readTree(line));
        return result;
    }

    private void custom(String body) throws Exception {
        Path src = Files.createDirectories(dir.resolve("custom"));
        Files.writeString(src.resolve("Example.java"), """
                import java.util.concurrent.locks.*;
                class Example {
                    private void start(Lock k) { k.lock(); }
                    private void end(Lock k) { k.unlock(); }
                    void run(Lock a, Lock b, boolean flag) {
                """ + body + "} }");
        test = snapshot("test", src.toString());
    }

    @Test void matchesEveryOracleSiteWithIndependentEvidence() throws Exception {
        var output = rows(cli("verify", model, test));
        assertEquals(14, output.size());
        var labels = Files.readAllLines(Path.of("fixtures/locks/oracle/sites.csv"));
        for (String row : labels.subList(1, labels.size())) {
            var fields = row.split(",");
            for (String mode : List.of("D", "Proposed")) {
                var hits = output.stream().filter(r -> r.get("mode").asText().equals(mode)
                        && r.get("line").asText().equals(fields[1])
                        && r.get("caller").asText().contains("#" + fields[0] + "(")).toList();
                assertEquals(1, hits.size());
                var finding = hits.getFirst();
                assertEquals(fields[3], finding.get("status").asText());
                assertTrue(finding.at("/evidence/path").size() >= 2);
                assertEquals(0, finding.at("/evidence/gaps").size());
                if (mode.equals("D")) assertTrue(finding.get("rule").isNull());
                else assertEquals(4, finding.at("/rule/supported").size());
            }
        }
    }

    @Test void unknownAliasAndTruncatedBranchesCannotCertifyRelease() throws Exception {
        custom("start(a); end(b);");
        var alias = rows(cli("verify", model, test));
        assertEquals(2, alias.size());
        for (var row : alias) {
            assertEquals("unknown", row.get("status").asText());
            assertTrue(row.at("/evidence/gaps").toString().contains("may_alias"));
        }
        custom("start(a); end(a);");
        for (var row : rows(cli("verify", model, test, "1"))) {
            assertEquals("unknown", row.get("status").asText());
            assertEquals("budget_exhausted", row.at("/evidence/gaps/0").asText());
        }
    }

    @Test void nestedFinallyAndConsistentBranchConstraints() throws Exception {
        custom("start(a); try { try { if (flag) return; } finally { if (flag) end(a); } }"
                + "finally { if (!flag) end(a); }");
        var findings = rows(cli("verify", model, test));
        assertEquals(2, findings.size());
        for (var r : findings) {
            assertEquals("satisfied", r.get("status").asText());
            assertEquals(2, r.at("/evidence/exits").asInt());
        }
    }

    @Test void changedBindingAndRepeatedAcquisitions() throws Exception {
        custom("Lock copy = a; start(copy); copy = new ReentrantLock(); start(copy); end(copy);");
        var result = rows(cli("verify", model, test));
        assertEquals("witnessed_deviation", result.get(1).get("status").asText());
        assertEquals("satisfied", result.get(3).get("status").asText());
        custom("start(a); start(a); end(a);");
        result = rows(cli("verify", model, test));
        assertEquals("witnessed_deviation", result.get(1).get("status").asText());
        assertEquals("satisfied", result.get(3).get("status").asText());
    }

    @Test void learnedRuleRequiresPathSupportEvenWhenAllItemsCooccur() throws Exception {
        Path src = Files.createDirectory(dir.resolve("negative"));
        String file = Files.readString(Path.of("fixtures/locks/train/Inventory.java"));
        Files.writeString(src.resolve("Inventory.java"), file.replace("reserve(key);", "reserve(key); reserve(key);"));
        fit(src.toString());
        var protocol = json.readTree(Path.of(model).toFile()).at("/protocols/0");
        assertEquals(4, protocol.get("eligible").asInt());
        assertEquals(1, protocol.get("violated").size());
        // take() depends on an opaque integer comparison. Its witness is not proven.
        assertEquals(1, protocol.get("unknown").size());
        assertEquals(2, protocol.get("supported").size());
        assertFalse(protocol.get("accepted").asBoolean());
        var outcomes = rows(cli("verify", model, test));
        assertEquals(7, outcomes.stream().filter(r -> r.get("status").asText().equals("abstained")).count());
        assertEquals(4, outcomes.stream().filter(r -> r.get("status").asText().equals("witnessed_deviation")).count());
    }

    @Test void incrementalColdWarmCorruptAndChangedMatchFull() throws Exception {
        String cache = dir.resolve("proofs").toString();
        String full = cli("verify", model, test);
        assertEquals(full, cli("verify", model, test, "4096", cache));
        assertTrue(stats.contains("cacheMisses=6"));
        assertEquals(full, cli("verify", model, test, "4096", cache));
        assertTrue(stats.contains("cacheHits=6"));
        try (var db = java.sql.DriverManager.getConnection("jdbc:sqlite:" + Path.of(cache, "proofs.db"));
             var sql = db.createStatement()) {
            sql.executeUpdate("UPDATE proof SET digest='bad' WHERE id=(SELECT min(id) FROM proof)");
        }
        assertEquals(full, cli("verify", model, test, "4096", cache));
        assertTrue(stats.contains("cacheMisses=1"));
        Path src = Files.createDirectory(dir.resolve("changed"));
        var text = Files.readString(Path.of("fixtures/locks/test/Counter.java"));
        Files.writeString(src.resolve("Counter.java"), text.replace("claim(key);\n        value = 0;",
                "claim(key); yieldKey(key);\n        value = 0;").replace("claim(key);\r\n        value = 0;",
                "claim(key); yieldKey(key);\r\n        value = 0;"));
        test = snapshot("test", src.toString());
        String changed = cli("verify", model, test);
        assertNotEquals(full, changed);
        assertEquals(changed, cli("verify", model, test, "4096", cache));
        assertTrue(stats.contains("cacheHits=5 cacheMisses=1"), stats);
        assertEquals(cli("verify", model, test, "1"), cli("verify", model, test, "1", cache));
        assertTrue(stats.contains("cacheHits=0"));
    }

    private JsonNode evidence(String body) throws Exception {
        custom(body);
        return rows(cli("verify", model, test)).getFirst().get("evidence");
    }

    @Test void aliasFollowsSelectedObjectAcrossReassignmentAndShortCircuit() throws Exception {
        var proof = evidence("""
                boolean copy = flag;
                Lock saved = flag ? (Lock)(a) : b;
                start(saved);
                saved = new ReentrantLock();
                if (copy || (false && b.tryLock())) end(a); else end(b);
                """);
        assertEquals("satisfied", proof.path("status").asText(), proof::toString);
        assertEquals(2, proof.path("exits").asInt());
    }

    @Test void cleanupRunsOnBreakContinueAndCatchReturn() throws Exception {
        for (var body : List.of(
                "for (;;) { start(a); try { break; } finally { end(a); } }",
                "do { start(a); try { continue; } finally { end(a); } } while(false);",
                "while(true) { start(a); end(a); break; }",
                "start(a); try { throw new IllegalArgumentException(); } catch (RuntimeException e) { end(a); }",
                "start(a); try { throw new IllegalArgumentException(); } catch (RuntimeException e) { return; } finally { end(a); }",
                "start(a); try { try { throw new Error(); } finally { end(a); } } catch (Error e) { return; }")) {
            var proof = evidence(body);
            assertEquals("satisfied", proof.path("status").asText(), body + proof);
        }
    }

    @Test void switchPreservesFallThroughAndDoesNotInventSelectorValues() throws Exception {
        for (var body : List.of("case 1: case 2: end(a); break; default: end(a);",
                "case 1 -> end(a); default -> end(a);"))
            assertEquals("satisfied", evidence("start(a); switch(1) {" + body + "}").path("status").asText());
        var partial = evidence("start(a); switch(1) {case 1: end(a);}");
        assertEquals("unknown", partial.path("status").asText());
        assertTrue(partial.path("gaps").toString().contains("unproven_guard"));
    }

    @Test void zeroIterationsAndUnresolvedCallKeepSeparateEvidence() throws Exception {
        custom("start(a); while (flag) { end(a); }");
        var loop = rows(cli("verify", model, test));
        assertTrue(loop.getFirst().at("/evidence/gaps").toString().contains("unmatched_release"));
        custom("a.lock(); missing(a);");
        assertEquals("unknown", rows(cli("verify", model, test)).getFirst().get("status").asText());
    }

    @Test void loopsConvergeWithoutDiscardingObligations() throws Exception {
        var balanced = evidence("for(int i=0;i<4;i++){ start(a); end(a); }");
        assertEquals("satisfied", balanced.path("status").asText(), balanced::toString);
        assertEquals(0, balanced.path("gaps").size());
        var forever = evidence("while(true){start(a);end(a);}");
        assertEquals("unknown", forever.path("status").asText());
        assertTrue(forever.path("gaps").toString().contains("cycle_without_exit"));
        var held = evidence("while(true){start(a);}");
        assertTrue(held.path("gaps").toString().contains("repeated_outstanding_site"));
        var allocated = evidence("while(true){Lock copy=new ReentrantLock();start(copy);end(copy);}");
        assertTrue(allocated.path("gaps").toString().contains("repeated_allocation"));
    }

    @Test void secondIterationMayExitAfterAliasAndGuardUpdates() throws Exception {
        var proof = evidence("""
                boolean first = true;
                Lock saved = b;
                start(a);
                while (true) {
                    if (!first) { end(saved); break; }
                    saved = a;
                    first = false;
                }
                """);
        assertEquals("satisfied", proof.path("status").asText(), proof::toString);
        assertTrue(proof.path("path").toString().contains("repeat WHILE_LOOP"));
        var deviation = evidence("boolean first=true; start(a); while(true){if(!first) break;first=false;}");
        assertEquals("witnessed_deviation", deviation.path("status").asText());
    }

    private JsonNode forwarded(String statement) throws Exception {
        var src = Files.createDirectories(dir.resolve("forward"));
        Files.writeString(src.resolve("Chain.java"), """
                import java.util.concurrent.locks.Lock;
                class Chain {
                    private void start(Lock k) { k.lock(); }
                    private void end(Lock k) { k.unlock(); }
                    private void inner(Lock x, Lock y) { start(y); }
                    private void outer(Lock x, Lock y) { inner(y, x); }
                    private void cleanup(Lock x, Lock y) { end(y); }
                    private void cycle(Lock x) { cycle(x); }
                    void run(Lock a, Lock b) { outer(a,b);
                """ + statement + "} }");
        test = snapshot("test",src.toString());
        var findings = rows(cli("verify",model,test));
        assertEquals(2,findings.size());
        return findings.getFirst().get("evidence");
    }

    @Test void composesOnlyResolvedForwardersAndSubstitutesSlots() throws Exception {
        var proof = forwarded("cleanup(b,a);");
        assertEquals("satisfied", proof.path("status").asText(), proof::toString);
        assertEquals("param[0]",proof.path("object").asText());
        assertTrue(proof.path("path").toString().contains("Chain#inner"));
        assertEquals("witnessed_deviation", forwarded("").path("status").asText());
        assertTrue(forwarded("cleanup(a,b);").path("gaps").toString().contains("may_alias"));
        assertTrue(forwarded("cycle(a);").path("gaps").toString().contains("summary_unresolved"));
    }

    @Test void calleeChangeInvalidatesCallerProofWithoutChangingCallSite() throws Exception {
        forwarded("cleanup(b,a);");
        var cache = dir.resolve("summaryCache").toString();
        String before = cli("verify",model,test,"4096",cache);
        assertEquals(before,cli("verify",model,test,"4096",cache));
        assertTrue(stats.contains("cacheHits=2 cacheMisses=0"),stats);
        var predictions = rows(before);
        assertEquals("satisfied", predictions.getFirst().path("status").asText());
        assertTrue(predictions.getLast().at("/evidence/gaps").toString().contains("outside_learned_pair"));
        var src = dir.resolve("forward");
        var file = src.resolve("Chain.java");
        Files.writeString(file,Files.readString(file).replace("end(y);", "end(x);"));
        test = snapshot("test",src.toString());
        String after = cli("verify",model,test,"4096",cache);
        assertTrue(stats.contains("cacheHits=0"));
        assertEquals(after,cli("verify",model,test));
        assertTrue(rows(after).getFirst().at("/evidence/gaps").toString().contains("may_alias"));
    }

    @Test void returningLockDoesNotProveLocalObligation() throws Exception {
        Path src = Files.createDirectory(dir.resolve("transfer"));
        Files.writeString(src.resolve("Owner.java"), """
                import java.util.concurrent.locks.Lock;
                class Owner { Lock take(Lock value) { value.lock(); return value; } }
                """);
        test = snapshot("test", src.toString());
        var outcomes = rows(cli("verify", model, test));
        assertEquals("unknown", outcomes.getFirst().get("status").asText());
        assertTrue(outcomes.getFirst().at("/evidence/gaps").toString().contains("possible_ownership_transfer"));
    }
}
