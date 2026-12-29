package org.semanticaudit;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.analysis.Reliability;
import org.semanticaudit.analysis.Reliability.*;
import org.semanticaudit.source.JavacFrontend;
import static org.junit.jupiter.api.Assertions.*;

class ReliabilityTest {
    private static Frozen frozen;
    private static Report report;

    @BeforeAll static void prepare() throws Exception {
        var parser = new JavacFrontend();
        frozen = Reliability.fit("train",parser.parse(Path.of("fixtures/reliability/train")));
        report = Reliability.evaluate(frozen,"digest","test",parser.parse(Path.of("fixtures/reliability/test")));
    }

    private Composite find(String method,String group) {
        return report.methods().stream().filter(m -> m.caller().contains("#"+method+"(") && m.group().equals(group))
                .findFirst().orElseThrow();
    }

    @Test void oppositeTemporalPoliciesCoexistAndKeepSeparateEvidence() {
        var pair = find("noon","STRICT");
        assertEquals(List.of("AFTER","BEFORE"),pair.obligations().stream().map(Decision::policy).toList());
        assertEquals(List.of("witnessed_deviation","satisfied"),pair.obligations().stream().map(Decision::status).toList());
        assertEquals("witnessed_deviation",pair.status());
        assertEquals("satisfied",find("dawn","BOUND").status());
        assertEquals("satisfied",find("mist","STRICT").status());
    }

    @Test void matchingRoleCannotPayAnotherFieldsObligation() {
        assertEquals("satisfied",find("winter","RAW").status());
        assertEquals("witnessed_deviation",find("winter","BOUND").status());
        var repeated = find("wind","BOUND").obligations();
        assertEquals(2,repeated.size());
        assertNotEquals(repeated.getFirst().offset(),repeated.getLast().offset());
        assertEquals("witnessed_deviation",repeated.getFirst().status());
        assertEquals("satisfied",repeated.getLast().status());
    }

    @Test void noAnchorAndConflictingEvidenceAreDistinct() {
        assertEquals("conflict",find("shade","CONSENSUS").obligations().getFirst().reason());
        assertEquals("unknown",find("shade","CONSENSUS").status());
        assertEquals("no_anchor",find("water","STRICT").obligations().getFirst().reason());
        assertEquals("satisfied",find("water","CONSENSUS").status());
        assertTrue(find("fog","STRICT").obligations().getFirst().reason().contains("may_alias"));
        assertEquals("unknown",find("hail","STRICT").status());
    }

    @Test void rejectSameSourceAndDifferentFieldTraining(@TempDir Path root) throws Exception {
        var parser = new JavacFrontend();
        assertThrows(IllegalArgumentException.class,() -> Reliability.evaluate(frozen,"digest","clone",
                parser.parse(Path.of("fixtures/reliability/train"))));
        Files.writeString(root.resolve("Pair.java"), """
                class Pair {
                    int a,b;
                    static void open(Pair p){p.a++;}
                    static void close(Pair p){p.b--;}
                    void one(Pair p){open(p);close(p);}
                    void two(Pair p){open(p);close(p);}
                    void three(Pair p){open(p);close(p);}
                }
                """);
        var other = Reliability.fit("other",parser.parse(root));
        assertFalse(other.model().rules().isEmpty());
        assertTrue(other.sameField().isEmpty());
    }
}
