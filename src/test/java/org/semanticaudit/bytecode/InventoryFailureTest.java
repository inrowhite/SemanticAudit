package org.semanticaudit.bytecode;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.bytecode.JarInventory.*;
import static org.junit.jupiter.api.Assertions.*;

class InventoryFailureTest {
    @TempDir Path dir;

    private Path archive(String name, int bytes) throws IOException {
        var file = dir.resolve(name);
        try (var out = new ZipOutputStream(Files.newOutputStream(file))) {
            out.putNextEntry(new ZipEntry("dummy.class"));
            out.write(new byte[bytes]);
        }
        return file;
    }

    private void expect(Path primary, List<Path> dependencies, Limits limits, int ordinal,
                        String stage, String reason) throws IOException {
        var failure = assertThrows(InputFailure.class, () -> JarInventory.scan(primary, dependencies, null, limits));
        String raw = failure.diagnosticJson();
        assertFalse(raw.contains(dir.getFileName().toString()));
        var diagnostic = new ObjectMapper().readTree(raw);
        assertEquals(1, diagnostic.required("version").asInt());
        assertEquals("inventory_error", diagnostic.required("kind").asText());
        assertEquals(ordinal, diagnostic.required("ordinal").asInt());
        assertEquals(ordinal == 0 ? "archive" : "dependency", diagnostic.required("role").asText());
        assertEquals(stage, diagnostic.required("stage").asText());
        assertEquals(reason, diagnostic.required("reason").asText());
    }

    @Test void roleAndOrdinalAreStableWithoutExceptionText() throws IOException {
        var primary = archive("primary.jar", 3);
        var dep = archive("first.jar", 1);
        var broken = Files.writeString(dir.resolve("broken.jar"), "broken");
        expect(primary, List.of(dep,broken), Limits.DEFAULT, 2, "read","archive_error");
        expect(broken, List.of(dep,broken), Limits.DEFAULT, 0, "read","archive_error");
        expect(primary, List.of(dir.resolve("absent.jar")), Limits.DEFAULT, 1, "open","input_unreadable");
        expect(dir.resolve("absent.jar"), List.of(), Limits.DEFAULT, 0, "open","input_unreadable");
        var r = JarInventory.scan(primary, List.of(dep), null, Limits.DEFAULT);
        assertEquals(1, r.diagnostics().get("invalid_class"));
        assertEquals(1, r.dependencyDiagnostics().size());
        assertEquals(Map.of("dependency_invalid_class",1,"dependency_no_parsed_classes",1),r.dependencyDiagnostics().getFirst());
    }

    @Test void distinguishPerArchiveAndSharedBudgets() throws IOException {
        var primary = archive("primary.jar", 3);
        var dep = archive("first.jar", 5);
        expect(primary, List.of(dep), new Limits(9999,99,10,4,10), 1, "budget","class_bytes_limit");
        expect(primary, List.of(dep), new Limits(9999,7,10,8,10), 1, "budget","expanded_bytes_limit");
        expect(primary, List.of(dep), new Limits(9999,99,1,8,10), 1, "budget","entry_limit");
        expect(primary, List.of(dep), new Limits(1,99,10,8,10), 0, "budget","archive_bytes");
        expect(primary, Collections.nCopies(65,dep), Limits.DEFAULT, 65, "budget","dependency_limit");
    }
}
