package org.semanticaudit;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.analysis.BusinessProtocol;
import org.semanticaudit.analysis.BusinessProtocol.*;
import org.semanticaudit.cli.Main;
import org.semanticaudit.source.JavacFrontend;
import org.semanticaudit.verification.ProtocolVerifier.Policy;
import static org.junit.jupiter.api.Assertions.*;

class BusinessTest {
    @TempDir Path dir;
    private static final Path ROOT = Path.of("fixtures/press");
    private final JavacFrontend frontend = new JavacFrontend();

    private BusinessProtocol load(Path root) throws IOException {
        return new BusinessProtocol(frontend.parse(root));
    }

    @Test void heldOutFamiliesAndRareSignaturesAreScoredSeparately() throws Exception {
        var train = load(ROOT.resolve("train"));
        var test = load(ROOT.resolve("test"));
        var model = train.fit(Group.VECTOR);
        var accepted = model.rules().stream().filter(Rule::accepted).toList();
        assertEquals(4, accepted.size());
        assertEquals(List.of(4,4,5,5), accepted.stream().map(Rule::eligible).sorted().toList());
        assertEquals(2, accepted.stream().filter(r -> r.policy() == Policy.BEFORE).count());
        var vector = test.evaluate(model).stream().filter(r -> r.group().equals("VECTOR")).toList();
        var exact = test.evaluate(train.fit(Group.EXACT));
        assertEquals(21, vector.size());
        assertEquals(vector.stream().map(Finding::status).toList(), exact.stream().map(Finding::status).toList());
        assertEquals(16, vector.stream().filter(r -> r.frequency() == 0).count());
        assertEquals(5, vector.stream().filter(r -> r.frequency() == 1).count());
        var labels = Files.readAllLines(ROOT.resolve("oracle/sites.csv"));
        for (String row : labels.subList(1, labels.size())) {
            var f = row.split(",");
            var hit = vector.stream().filter(r -> r.file().equals(f[0]) && r.line() == Long.parseLong(f[1]))
                    .findFirst().orElseThrow();
            assertEquals(Long.parseLong(f[3]), hit.frequency());
            if (f[2].equals("emboss")) {
                assertEquals("abstained", hit.status());
                assertEquals("below_cutoff", hit.reason());
            } else {
                assertEquals(f[4], hit.rule().policy().name());
                assertEquals(f[5], hit.status(), row);
            }
        }
    }

    @Test void swappingOnlyTrainingPartnersChangesFrozenRules() throws Exception {
        String source = Files.readString(ROOT.resolve("train/Press.java"));
        // Swap the effects while leaving names, callers and control flow unchanged.
        Files.writeString(dir.resolve("Press.java"), source.replace("++x.labels", "--x.credits")
                .replace("s.labels++", "s.credits--").replace("x.credits--", "x.labels++")
                .replace("x.credits -= 1", "x.labels += 1"));
        var original = load(ROOT.resolve("train")).fit(Group.VECTOR);
        var swapped = load(dir).fit(Group.VECTOR);
        var heldout = load(ROOT.resolve("test"));
        assertEquals("satisfied", poster(heldout.evaluate(original)).status());
        assertEquals("witnessed_deviation", poster(heldout.evaluate(swapped)).status());
        assertEquals("satisfied", poster(heldout.evaluate(original)).status());
    }

    private Finding poster(List<Finding> results) {
        return results.stream().filter(r -> r.group().equals("VECTOR") && r.caller().contains("#poster(")
                && r.effect().equals("sheets/1")).findFirst().orElseThrow();
    }

    @Test void effectsMustBeUnconditionalInstanceWritesOfUnitMagnitude() throws Exception {
        Files.writeString(dir.resolve("X.java"), """
                final class X {
                    int value;
                    static int total;
                    static void inc(X x) { x.value++; }
                    static void dec(X x) { x.value = x.value - 1; }
                    static void many(X x) { x.value += 2; }
                    static void conditional(X x) { if (x != null) x.value++; }
                    static void global(X x) { x.total++; }
                    static void mixed(X x, X y) { x.value = y.value + 1; }
                }
                """);
        var writes = frontend.parse(dir).getFirst().methods().stream().map(m -> m.mutation())
                .filter(Objects::nonNull).toList();
        assertEquals(List.of(1,-1), writes.stream().map(w -> w.delta()).toList());
    }

    @Test void zeroIterationsWitnessOnlyTheAfterObligation() throws Exception {
        Files.writeString(dir.resolve("Other.java"), """
                final class Other {
                    int sheets, labels;
                    static void a(Other x) { x.sheets++; }
                    static void b(Other x) { x.labels++; }
                    void pair(Other x, Other y) { a(x); b(y); }
                    void repeat(Other x, boolean flag) { a(x); while (flag) b(x); }
                }
                """);
        var model = load(ROOT.resolve("train")).fit(Group.VECTOR);
        var results = load(dir).evaluate(model).stream().filter(r -> r.group().equals("VECTOR")).toList();
        assertEquals(4, results.size());
        var deviations = results.stream().filter(r -> r.status().equals("witnessed_deviation")).toList();
        assertEquals(1, deviations.size());
        var hit = deviations.getFirst();
        assertTrue(hit.caller().contains("repeat"));
        assertEquals("AFTER", hit.rule().policy().name());
        assertTrue(hit.proof().path().toString().contains("flag=false"));
        assertEquals(3, results.stream().filter(r -> r.status().equals("unknown")).count());
        assertTrue(hit.proof().gaps().isEmpty());
        assertTrue(results.stream().filter(r -> r.status().equals("unknown"))
                .allMatch(r -> !r.proof().gaps().isEmpty()));
    }

    private byte[] run(String... args) throws Exception {
        var out = new ByteArrayOutputStream();
        Main.run(args, out, new PrintStream(OutputStream.nullOutputStream()));
        return out.toByteArray();
    }

    @Test void businessCliRejectsWrongSplitsAndDuplicatedFiles() throws Exception {
        String db = dir.resolve("facts.db").toString();
        var source = ROOT.resolve("train").toString();
        var train = Files.write(dir.resolve("train.jsonl"), run("train", source, db)).toString();
        assertThrows(IOException.class, () -> run("test", source, db));
        var copy = Files.createDirectory(dir.resolve("copy"));
        Files.copy(ROOT.resolve("train/Press.java"), copy.resolve("Press.java"));
        var duplicate = Files.write(dir.resolve("other.jsonl"), run("test", copy.toString(), db)).toString();
        assertThrows(IOException.class, () -> run("business-fit", duplicate));
        var model = Files.write(dir.resolve("model.json"), run("business-fit", train));
        assertThrows(IOException.class, () -> run("business-evaluate", model.toString(), duplicate));
        var test = Files.write(dir.resolve("test.jsonl"), run("test", ROOT.resolve("test").toString(), db));
        assertThrows(IOException.class, () -> run("business-evaluate", model.toString(), train));
        assertArrayEquals(run("business-evaluate", model.toString(), test.toString()),
                run("business-evaluate", model.toString(), test.toString()));
        assertArrayEquals(Files.readAllBytes(model), run("business-fit", train));
    }
}
