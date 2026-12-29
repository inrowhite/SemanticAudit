package org.semanticaudit;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.bytecode.JarInventory;
import org.semanticaudit.semantic.CounterBehavior;
import org.semanticaudit.source.JavacFrontend;
import static org.junit.jupiter.api.Assertions.*;

class FieldIdentityTest {
    @TempDir Path dir;

    private CounterBehavior.Report compare(String source) throws IOException {
        var file = Files.writeString(dir.resolve("Top.java"), source);
        var classes = Files.createDirectory(dir.resolve("classes"));
        var units = new JavacFrontend().parse(dir);
        assertTrue(units.getFirst().problems().isEmpty());
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none",
                "-implicit:none", "-g:none", "-classpath", classes.toString(), "-sourcepath", classes.toString(),
                "-d", classes.toString(), file.toString()));
        var jar = dir.resolve("fixture.jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar));
             var files = Files.walk(classes)) {
            for (var path : files.filter(Files::isRegularFile).sorted().toList()) {
                out.putNextEntry(new JarEntry(classes.relativize(path).toString().replace('\\', '/')));
                Files.copy(path, out);
                out.closeEntry();
            }
        }
        return JarInventory.compareCounters(jar, "fixture", CounterBehavior.source(units));
    }

    @Test void fieldDeclarationUsesBinaryOwnerOnBothFrontends() throws IOException {
        var report = compare("""
                package exercise;
                class Top {
                    int stock;
                    static void add(Top p) { p.stock++; }
                    int balance() { return stock; }
                    static class Nested {
                        int stock;
                        static void add(Nested p) { p.stock++; }
                        int balance() { return stock; }
                    }
                }
                """);
        assertEquals(Map.of("match", 4), report.counts());
        for (var row : report.rows()) {
            String field = row.id().startsWith("exercise.Top#") ? "exercise.Top#stock" : "exercise.Top$Nested#stock";
            assertEquals(field, row.source().effect().field());
            assertEquals(field, row.binary().effect().field());
            assertEquals(row.id().contains("#add(") ? 1 : 0, row.source().effect().delta());
        }
    }

    @Test void inheritedReferenceIsNotANewDeclarationAndHiddenFieldsStayDistinct() throws IOException {
        var report = compare("""
                package exercise;
                class Top {
                    int stock;
                    static class Child extends Top {
                        static void add(Child p) { p.stock++; }
                        int balance() { return stock; }
                    }
                    static class Other extends Top {
                        int stock;
                        static void add(Other p) { p.stock++; }
                        int balance() { return stock; }
                    }
                }
                """);
        assertEquals(Map.of("match", 2, "source_only", 2), report.counts());
        for (var row : report.rows()) {
            if (row.id().startsWith("exercise.Top$Child#")) {
                assertEquals("exercise.Top#stock", row.source().effect().field());
                // A symbolic reference via Child alone does not prove which class declares the field.
                assertNull(row.binary().effect());
                assertNotNull(row.binary().reason());
            } else {
                assertEquals("exercise.Top$Other#stock", row.source().effect().field());
                assertEquals("match", row.status());
            }
        }
    }

    @Test void unboundFieldNeverFallsBackToNearbyDeclaration() throws IOException {
        Files.writeString(dir.resolve("Top.java"), """
                class Top {
                    int stock;
                    int balance() { return stock; }
                    static void add(Missing p) { p.stock++; }
                    static int read(Missing p) { return p.stock; }
                }
                """);
        var unit = new JavacFrontend().parse(dir).getFirst();
        assertFalse(unit.problems().isEmpty());
        assertEquals(3, unit.methods().size());
        for (var method : unit.methods()) {
            assertNull(method.mutation());
            if (method.name().equals("balance")) assertEquals("Top#stock", method.returnedField());
            else assertNull(method.returnedField());
        }
    }

    @Test void localAndAnonymousDeclarationsNeverShareAnEmptyOwner() throws IOException {
        var report = compare("""
                package exercise;
                class Top {
                    Object first() {
                        class Local { int stock; int read() { return stock; } }
                        return new Local();
                    }
                    Object second() {
                        return new Object() { int stock; int read() { return stock; } };
                    }
                }
                """);
        var owners = new HashSet<String>();
        for (var row : report.rows()) if (row.id().endsWith("#read()I")) {
            assertEquals("match", row.status());
            String owner = row.id().substring(0, row.id().indexOf('#'));
            assertTrue(owner.startsWith("exercise.Top$"));
            assertEquals(owner + "#stock", row.source().effect().field());
            owners.add(owner);
        }
        assertEquals(2, owners.size());
    }
}
