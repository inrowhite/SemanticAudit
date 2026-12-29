package org.semanticaudit;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.cli.Main;
import org.semanticaudit.cli.Experiment.*;
import org.semanticaudit.mining.Associations;
import org.semanticaudit.semantic.Corpus;
import org.semanticaudit.semantic.Features.Mode;
import org.semanticaudit.source.JavacFrontend;
import static org.junit.jupiter.api.Assertions.*;

class LearningTest {
    @TempDir Path dir;
    private final ObjectMapper json = new ObjectMapper();
    private static final Path ROOT = Path.of("fixtures/locks");

    private byte[] cli(String... args) throws Exception {
        var out = new ByteArrayOutputStream();
        Main.run(args, out, new PrintStream(OutputStream.nullOutputStream()));
        return out.toByteArray();
    }

    private String facts(String split, Path root) throws Exception {
        byte[] rows = cli(split, root.toString(), dir.resolve("db.db").toString());
        return Files.write(dir.resolve(split + ".jsonl"), rows).toString();
    }

    @Test void comparesBaselinesAndExposesLimitsOfCooccurrence() throws Exception {
        var train = facts("train", ROOT.resolve("train"));
        var bytes = cli("fit", train);
        var model = json.readValue(bytes, Model.class);
        assertEquals(List.of(0,0,2), model.baselines().stream().map(b -> b.rules().size()).toList());
        var c = model.baselines().get(2);
        assertEquals(2, c.roles().clusters().size());
        for (var r : c.rules()) {
            assertEquals(4, r.support());
            assertEquals(4, r.eligible());
            assertEquals(4, new HashSet<>(r.examples()).size());
            assertNotEquals(r.trigger(), r.required());
        }
        var path = Files.write(dir.resolve("model.json"), bytes);
        var test = facts("test", ROOT.resolve("test"));
        var report = json.readValue(cli("evaluate", path.toString(), test), Report.class);
        for (var baseline : report.baselines()) {
            assertEquals(12, baseline.results().size());
            assertTrue(baseline.results().stream().allMatch(r -> r.trainingFrequency() == 0));
        }
        var result = report.baselines().get(2);
        var byName = new TreeMap<String,String>();
        result.assignments().forEach((id, a) -> byName.put(id.split("#")[1].split("\\(")[0], a.cluster()));
        assertNotNull(byName.get("pin"));
        assertEquals(byName.get("pin"), byName.get("claim"));
        assertEquals(byName.get("unpin"), byName.get("yieldKey"));
        assertNotEquals(byName.get("pin"), byName.get("unpin"));
        assertEquals(List.of(50L), result.results().stream().filter(r -> r.status().equals("missing_item"))
                .map(Associations.Result::line).toList());
        assertEquals(11, result.results().stream().filter(r -> r.status().equals("cooccurs")).count());
    }

    @Test void testChangesCannotChangeModel() throws Exception {
        var train = facts("train", ROOT.resolve("train"));
        var bytes = cli("fit", train);
        var model = Files.write(dir.resolve("model.json"), bytes);
        Path root = Files.createDirectory(dir.resolve("heldout"));
        for (String name : List.of("alpha", "beta")) {
            Files.writeString(root.resolve("Other.java"), "class Other { void " + name + "() {} }");
            cli("evaluate", model.toString(), facts("test", root));
            assertArrayEquals(bytes, Files.readAllBytes(model));
            assertArrayEquals(bytes, cli("fit", train));
        }
    }

    @Test void rejectsWrongSplitOldIrOverlapAndTampering() throws Exception {
        var train = facts("train", ROOT.resolve("train"));
        var model = Files.write(dir.resolve("model.json"), cli("fit", train));
        assertThrows(IOException.class, () -> facts("test", ROOT.resolve("train")));
        Path duplicate = Files.createDirectory(dir.resolve("copy"));
        Files.copy(ROOT.resolve("train/Inventory.java"), duplicate.resolve("Inventory.java"));
        var test = facts("test", duplicate);
        assertThrows(IOException.class, () -> cli("fit", test));
        assertThrows(IOException.class, () -> cli("evaluate", model.toString(), train));
        assertThrows(IOException.class, () -> cli("evaluate", model.toString(), test));
        var path = Path.of(train);
        var original = Files.readString(path);
        for (int old : List.of(6, 7)) {
            Files.writeString(path, original.replace("\"version\":8", "\"version\":" + old));
            assertThrows(IOException.class, () -> cli("fit", train));
        }
        Files.writeString(path, original.replace("Inventory.java", "Other.java"));
        assertThrows(IOException.class, () -> cli("fit", train));
    }

    @Test void removingSupportingPairsDropsBothRules() throws Exception {
        var source = Files.readString(ROOT.resolve("train/Inventory.java"));
        Files.writeString(dir.resolve("Inventory.java"), source.replace("surrender(key);", ""));
        var corpus = Corpus.extract(new JavacFrontend().parse(dir));
        var c = Associations.fit(corpus, Mode.C, 3, 0.8);
        assertEquals(6, corpus.sites().size());
        assertTrue(c.rules().isEmpty());
        var relaxed = Associations.fit(corpus, Mode.C, 2, 0.5);
        assertTrue(relaxed.rules().stream().anyMatch(r -> r.support() == 2 && r.eligible() == 4
                && r.confidence() == 0.5 && r.counterexamples().size() == 2));
    }

    @Test void rejectsConditionalDelegationAndAbstainsOnUnknownEffect() throws Exception {
        Files.writeString(dir.resolve("Other.java"), """
                import java.util.concurrent.locks.Lock;
                class Other {
                    private void a(Lock l) { l.lock(); }
                    private void b(Lock l) { if (l != null) l.unlock(); }
                    private void c(Lock l) { l.newCondition(); }
                    void work(Lock l) { a(l); b(l); }
                }
                """);
        var test = Corpus.extract(new JavacFrontend().parse(dir));
        assertEquals(2, test.operations().size());
        var train = Corpus.extract(new JavacFrontend().parse(ROOT.resolve("train")));
        var result = Associations.fit(train, Mode.C, 3, 0.8).evaluate(test);
        assertEquals("unknown", result.results().getFirst().status());
        assertTrue(result.assignments().values().stream().anyMatch(a -> a.reason().equals("below_cutoff")));
    }
}
