package org.semanticaudit;

import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.parallel.Isolated;
import org.semanticaudit.analysis.Reliability;
import org.semanticaudit.cluster.CompleteLinkage;
import org.semanticaudit.cluster.RoleModel;
import org.semanticaudit.semantic.Features;
import org.semanticaudit.source.JavacFrontend;
import static org.junit.jupiter.api.Assertions.*;

@Isolated
class LinkageTest {
    private static final String STRATEGY = "semanticaudit.linkage";
    private static final String BUDGET = STRATEGY + ".maxBytes";
    private final String previousStrategy = System.getProperty(STRATEGY);
    private final String previousBudget = System.getProperty(BUDGET);

    @BeforeEach void resetBudget() { System.clearProperty(BUDGET); }

    @AfterEach void restore() {
        restore(STRATEGY, previousStrategy);
        restore(BUDGET, previousBudget);
    }

    private static void restore(String key, String old) {
        if (old == null) System.clearProperty(key);
        else System.setProperty(key, old);
    }

    private static SortedMap<String,Double> unit(int... weights) {
        var v = new TreeMap<String,Double>();
        for (int i = 0; i < weights.length; i++) if (weights[i] != 0) v.put("d" + i, (double)weights[i]);
        double norm = Math.sqrt(v.values().stream().mapToDouble(x -> x*x).sum());
        v.replaceAll((k, x) -> x / norm);
        return v;
    }

    private static RoleModel fit(String strategy, Map<String,SortedMap<String,Double>> vectors,
                                 double cutoff, Map<String,Integer> directions) {
        System.setProperty(STRATEGY, strategy);
        return RoleModel.fitVectors(Features.Mode.LOCAL, cutoff, new TreeMap<>(), new TreeMap<>(vectors),
                new TreeMap<>(directions));
    }

    private static RoleModel equivalent(Map<String,SortedMap<String,Double>> vectors,
                                        double cutoff, Map<String,Integer> directions) {
        var expected = fit("reference", vectors, cutoff, directions);
        var actual = fit("cached", vectors, cutoff, directions);
        assertEquals(expected, actual);
        assertEquals(expected, fit("cached", vectors, cutoff, directions));
        for (var e : vectors.entrySet()) {
            Integer direction = directions.get(e.getKey());
            assertEquals(expected.assignVector(e.getValue(), direction), actual.assignVector(e.getValue(), direction));
        }
        return actual;
    }

    @Test void tiesChooseLexicalPairAndCutoffIsInclusive() {
        var vectors = Map.of("c", unit(4,-3), "b", unit(4,3), "a", unit(1));
        assertEquals(Map.of("a", List.of("a","b"), "c", List.of("c")),
                equivalent(vectors, 0.8, Map.of()).clusters());
        assertEquals(3, equivalent(vectors, Math.nextUp(0.8), Map.of()).clusters().size());
        assertEquals(2, equivalent(vectors, Math.nextDown(0.8), Map.of()).clusters().size());
    }

    @Test void directedSparseCosinesKeepTheirLastBitAfterMergingNonAdjacentKeys() {
        var ac = unit(5,9,5,8,9);
        var b = unit(1,5,0,7,7);
        double cutoff = 0.9135268595110674;
        assertEquals(cutoff, Features.cosine(ac,b));
        assertEquals(Math.nextDown(cutoff), Features.cosine(b,ac));
        // After (a,c), the reference visits (c,b), even though the original pair was (b,c).
        assertEquals(Map.of("a", List.of("a","c","b")),
                equivalent(Map.of("a", ac, "b", b, "c", ac), cutoff, Map.of()).clusters());

        // The opposite rounding error must not introduce a merge either.
        var a = unit(2,2,4,5);
        var c = new TreeMap<String,Double>(Comparator.reverseOrder());
        c.putAll(a);
        b = unit(4,2,2,5);
        cutoff = Features.cosine(a,b);
        assertEquals(Math.nextDown(cutoff), Features.cosine(c,b));
        assertEquals(Map.of("a", List.of("a","c"), "b", List.of("b")),
                equivalent(Map.of("a", a, "b", b, "c", c), cutoff, Map.of()).clusters());
    }

    @Test void directionsAndAbstentionReasonsAreStable() {
        var v = Map.of("a", unit(1), "b", unit(1), "c", unit(0,1));
        var split = equivalent(v, 0.7, Map.of("a",1, "b",-1, "c",1));
        assertEquals(3, split.clusters().size());
        assertEquals("unknown_direction", split.assignVector(unit(1), null).reason());
        assertEquals("ambiguous", split.assignVector(unit(1,1), 1).reason());
        assertEquals("below_cutoff", split.assignVector(unit(0,0,1), -1).reason());
        assertEquals("b", split.assignVector(unit(1), -1).cluster());
        var oneWay = equivalent(v, 0.7, Map.of("a",1, "b",1, "c",1));
        assertEquals("direction_conflict", oneWay.assignVector(unit(1), -1).reason());
        for (var strategy : List.of("reference", "cached"))
            assertThrows(IllegalArgumentException.class, () -> fit(strategy, v, 0.7, Map.of("a",1)));
    }

    @Test void seededSparseMergesMatchAllMembershipAndOrdering() {
        var random = new Random(21073);
        for (int n = 0; n <= 20; n++) {
            var vectors = new TreeMap<String,SortedMap<String,Double>>();
            var directions = new TreeMap<String,Integer>();
            for (int i = 0; i < n; i++) {
                int[] weights = new int[11];
                weights[i % 3] = 4;
                for (int j = 0; j < 4; j++) weights[3 + random.nextInt(8)] = random.nextInt(-2, 3);
                vectors.put("op" + i, unit(weights));
                directions.put("op" + i, random.nextBoolean() ? 1 : -1);
            }
            equivalent(vectors, 0.7, directions);
            equivalent(vectors, 0.0, Map.of());
        }
    }

    @Test void boundedCacheAndZeroBudgetFallbackAreObservable() {
        var v = new TreeMap<String,SortedMap<String,Double>>();
        for (int i = 0; i < 16; i++) v.put("op" + i, unit(1));
        var counts = new ArrayList<CompleteLinkage.Stats>();
        var models = new ArrayList<RoleModel>();
        for (var strategy : List.of("reference", "cached", "cached")) {
            if (counts.size() == 2) System.setProperty(BUDGET, "0");
            CompleteLinkage.startCounting();
            try { models.add(fit(strategy, v, 0.7, Map.of())); }
            finally { counts.add(CompleteLinkage.stopCounting()); }
        }
        assertEquals(1, new HashSet<>(models).size());
        assertEquals(1, models.getFirst().clusters().size());
        var reference = counts.getFirst();
        var cached = counts.get(1);
        var fallback = counts.getLast();
        assertEquals(1240, reference.cosines());
        assertTrue(cached.cosines() > 0 && cached.cosines() <= v.size() * (v.size() - 1));
        assertTrue(cached.comparisons() < reference.comparisons());
        assertTrue(cached.cacheBytes() > 0 && cached.cacheBytes() <= CompleteLinkage.MAX_CACHE_BYTES);
        assertEquals(0, cached.fallbacks());
        assertEquals(1, fallback.fallbacks());
        assertEquals(0, fallback.cacheBytes());
        assertEquals(reference.cosines(), fallback.cosines());
    }

    @Test void fittedBusinessRulesPredictionsAndUnknownEvidenceAreIdentical() throws Exception {
        var frontend = new JavacFrontend();
        var train = frontend.parse(Path.of("fixtures/reliability/train"));
        var test = frontend.parse(Path.of("fixtures/reliability/test"));
        System.setProperty(STRATEGY, "reference");
        var reference = Reliability.fit("train", train);
        var expected = Reliability.evaluate(reference, "model", "test", test);
        System.setProperty(STRATEGY, "cached");
        var cached = Reliability.fit("train", train);
        var actual = Reliability.evaluate(cached, "model", "test", test);
        assertFalse(reference.model().rules().isEmpty());
        assertEquals(reference, cached);
        assertEquals(expected, actual);
        var decisions = actual.methods().stream().flatMap(m -> m.obligations().stream()).toList();
        assertTrue(decisions.stream().anyMatch(d -> d.status().equals("abstained") && "no_anchor".equals(d.reason())));
        assertTrue(decisions.stream().anyMatch(d -> d.status().equals("unknown") && d.reason().contains("may_alias")));
    }
}
