package org.semanticaudit;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.framework.PrintPilot;
import org.semanticaudit.source.JavacFrontend;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIf("webPrepared")
class WebPilotTest {
    private static final Path SOURCE = Path.of("fixtures/web/src/Pilot.java");
    private static final Path LIB = Path.of(".semantic-audit/web-lib");
    @TempDir Path temp;

    static boolean webPrepared() { return Files.isDirectory(LIB); }

    private PrintPilot.Report inspect(String before, String after) throws IOException {
        String input = Files.readString(SOURCE);
        assertTrue(input.contains(before));
        Files.writeString(temp.resolve("Pilot.java"), input.replace(before, after));
        var jars = new ArrayList<Path>();
        for (String row : Files.readAllLines(Path.of("fixtures/web/dependencies.csv")).stream().skip(1).toList()) {
            String[] parts = row.split(",");
            Path jar = LIB.resolve(parts[1] + "-" + parts[2] + ".jar");
            if (Files.exists(jar)) jars.add(jar);
        }
        var unit = new JavacFrontend(jars).parse(temp).getFirst();
        return new PrintPilot(unit).report();
    }

    @Test void explicitClasspathIsRequiredAndScoped() throws Exception {
        assertFalse(new JavacFrontend().parse(SOURCE.getParent()).getFirst().problems().isEmpty());
        var r = inspect("String ticket", "String ticket");
        assertEquals(8, r.cases().size());
        assertEquals(List.of("mvc:/preview","implicit:A:J","query:A:J"), r.cases().get("/preview").events());
        assertEquals(List.of("mvc:/local","explicit:A:J","query:A:J"), r.cases().get("/local").events());
        assertEquals("unknown", r.incompleteProfile().status());
        assertTrue(r.incompleteProfile().bindings().isEmpty());
    }

    @Test void symbolicOriginsFollowArgumentReordering() throws Exception {
        var r = inspect("checks.require(other, job);", "checks.require(actor, other);");
        var trace = r.cases().get("/operator-copy");
        assertEquals("different_job", trace.bindings().getFirst().comparison());
        assertEquals("same_pair", trace.bindings().getLast().comparison());
        assertEquals("explicit:A:B", trace.events().get(1));
    }

    @Test void unsupportedExpressionIsNotExecuted() throws Exception {
        var r = inspect("@checks.ready(#p1,#p0)", "@checks.ready(#operator,#ticket)");
        assertEquals(List.of("unsupported_expression"), r.cases().get("/preview").gaps());
        assertEquals("unknown", r.cases().get("/preview").status());
    }

    @Test void unknownMapperParameterRetainsReason() throws Exception {
        var r = inspect("#{job}", "#{unresolved}");
        assertEquals(List.of("mapper_binding"), r.cases().get("/manual").gaps());
        assertEquals("unknown", r.cases().get("/manual").status());
    }

    @Test void omittedConfigurationDoesNotInventImplicitEvents() throws Exception {
        var r = inspect("@EnableMethodSecurity", "");
        assertEquals(List.of("method_configuration_unknown"), r.cases().get("/preview").gaps());
        assertEquals(List.of("mvc:/preview"), r.cases().get("/preview").events());
    }
}
