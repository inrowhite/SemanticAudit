package org.semanticaudit;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.analysis.BusinessProtocol;
import org.semanticaudit.analysis.BusinessProtocol.*;
import org.semanticaudit.cluster.RoleModel;
import org.semanticaudit.semantic.*;
import org.semanticaudit.source.JavacFrontend;
import static org.junit.jupiter.api.Assertions.*;

class EmbeddingTest {
    private final JavacFrontend frontend = new JavacFrontend();
    private static final Path ROOT = Path.of("fixtures/roles");
    @TempDir Path temp;

    @Test void resolvesReadersByFieldSymbolAndRejectsImpureReaders() throws Exception {
        Files.writeString(temp.resolve("X.java"), """
                class X {
                    int same;
                    int stock() { return this.same; }
                    int wrong() { same++; return same; }
                    static void change(X x) { x.same++; }
                }
                class Y {
                    long same;
                    static long credits(Y y) { return y.same; }
                    static void move(int unused, Y y) { y.same--; }
                }
                """);
        var views = LocalEmbedding.inputs(frontend.parse(temp));
        assertEquals(2, views.size());
        var a = views.get("X#change(LX;)V");
        var b = views.get("Y#move(ILY;)V");
        assertEquals(List.of("stock"), a.readers());
        assertEquals(List.of("credits"), b.readers());
        assertEquals(1, b.slot());
        assertEquals("long", b.type());
        assertTrue(new FieldEmbedding().normalized(b).containsKey("source:arg1"));
    }

    @Test void hardConstraintsOverrideEvenIdenticalExternalVectors() throws Exception {
        var stub = new LocalEmbedding() {
            int requests;
            public String modelId() { return "constant-v1"; }
            public Map<String,Double> encode(Input in) {
                requests++;
                return Map.of("x", -2.0, "y", 1.0);
            }
        };
        var train = new BusinessProtocol(frontend.parse(ROOT.resolve("train")), stub);
        var constrained = train.fit(Group.ENHANCED);
        var roles = constrained.associations().roles();
        assertEquals(2, roles.clusters().size());
        for (var members : roles.clusters().values())
            assertEquals(1, members.stream().map(roles.directions()::get).distinct().count());
        assertEquals(1, train.fit(Group.NO_DIRECTION).associations().roles().clusters().size());
        assertEquals(6, stub.requests);
        var v = roles.vectors().get(roles.vectors().firstKey());
        assertEquals("unknown_direction", roles.assignVector(v, null).reason());
        for (int sign : List.of(1,-1))
            assertEquals(sign, roles.directions().get(roles.assignVector(v, sign).cluster()));
        var test = new BusinessProtocol(frontend.parse(ROOT.resolve("dev")));
        assertThrows(IllegalArgumentException.class, () -> test.predictRoles(constrained));
    }

    @Test void tiesAbstainAndInvalidVectorsFail() {
        var vectors = new TreeMap<String, SortedMap<String,Double>>();
        vectors.put("a", new TreeMap<>(Map.of("a",1.0)));
        vectors.put("b", new TreeMap<>(Map.of("b",1.0)));
        var roles = RoleModel.fitVectors(Features.Mode.LOCAL, .7, new TreeMap<>(), vectors,
                new TreeMap<>(Map.of("a",1,"b",1)));
        var tied = Map.of("a",Math.sqrt(.5),"b",Math.sqrt(.5));
        assertEquals("ambiguous", roles.assignVector(tied, 1).reason());
        assertEquals("direction_conflict", roles.assignVector(tied, -1).reason());
        for (double bad : new double[]{0,Double.NaN,Double.POSITIVE_INFINITY}) {
            var invalid = new LocalEmbedding() {
                public String modelId() { return "bad"; }
                public Map<String,Double> encode(Input input) { return Map.of("x",bad); }
            };
            assertThrows(IllegalArgumentException.class, () ->
                    invalid.normalized(new LocalEmbedding.Input("m","field","int",0,List.of())));
        }
    }

    @Test void unseenFamiliesTransferWithoutUsingCallerOrTestLabels() throws Exception {
        var train = new BusinessProtocol(frontend.parse(ROOT.resolve("train")));
        var enhanced = train.fit(Group.ENHANCED);
        var test = new BusinessProtocol(frontend.parse(ROOT.resolve("test")));
        var predictions = test.predictRoles(enhanced);
        assertEquals(20, predictions.size());
        assertEquals(16, predictions.stream().filter(p -> p.cluster() != null).count());
        for (var p : predictions) {
            if (p.cluster() != null)
                assertEquals(p.delta(), enhanced.associations().roles().directions().get(p.cluster()));
        }
        assertEquals(6, test.predictRoles(train.fit(Group.EXACT)).stream().filter(p -> p.cluster() != null).count());
        assertEquals(12, test.predictRoles(train.fit(Group.READ_KEY)).stream().filter(p -> p.cluster() != null).count());
        var results = test.evaluate(enhanced);
        assertEquals(10, results.size());
        for (var line : Files.readAllLines(ROOT.resolve("oracle/sites.csv")).subList(1,11)) {
            var f = line.split(",");
            var hit = results.stream().filter(r -> r.caller().contains("." + f[0] + "#" + f[1] + "(")
                    && r.target().contains("#" + f[2] + "(")).findFirst().orElseThrow();
            assertEquals(f[3], hit.status());
        }
        String original = Files.readString(ROOT.resolve("test/Bin.java"));
        Files.writeString(temp.resolve("Bin.java"), original.substring(0, original.indexOf("void route")) + "}");
        var withoutCallers = new BusinessProtocol(frontend.parse(temp));
        assertEquals(predictions.stream().filter(p -> p.id().startsWith("trial.Bin#")).toList(),
                withoutCallers.predictRoles(enhanced));
    }

    @Test void previousFailureIsNotHardCodedAway() throws Exception {
        var train = new BusinessProtocol(frontend.parse(Path.of("fixtures/press/train")));
        var test = new BusinessProtocol(frontend.parse(Path.of("fixtures/press/test")));
        var renamed = test.evaluate(train.fit(Group.ENHANCED)).stream()
                .filter(r -> r.target().contains("#emboss(")).findFirst().orElseThrow();
        assertEquals("abstained", renamed.status());
        assertEquals("below_cutoff", renamed.reason());
    }
}
