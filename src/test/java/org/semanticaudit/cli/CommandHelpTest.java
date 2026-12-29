package org.semanticaudit.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class CommandHelpTest {
    private static final List<String> COMMANDS = List.of("train","test","batch","fit","evaluate","verify",
            "business-fit","business-evaluate","transfer-fit","transfer-evaluate","reliability-fit",
            "reliability-evaluate","counter-compare","jar-stats","report","history","web-pilot");
    private final ObjectMapper json = new ObjectMapper();
    @TempDir Path dir;

    private record Result(int code, String out, String err) {}
    private Result call(String... args) {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int code = Main.launch(args, out, new PrintStream(err, true, UTF_8));
        return new Result(code, out.toString(UTF_8), err.toString(UTF_8));
    }

    @Test void versionIsAnIsolatedGlobalOption() {
        var result = call("--version");
        assertEquals(0, result.code);
        assertEquals("", result.err);
        String version = Objects.requireNonNullElse(Main.class.getPackage().getImplementationVersion(), "development");
        assertEquals("SemanticAudit " + version + "\n", result.out);
        assertTrue(call("--help").out.startsWith(result.out.strip() + " ·"));
        usage("--version", "extra");
    }

    @Test void helpListsEveryCommandAndNeverReadsInputs() {
        for (var flag : List.of("--help","-h")) {
            var root = call(flag);
            assertEquals(0, root.code);
            assertTrue(root.err.isEmpty());
            for (String cmd : COMMANDS) {
                assertTrue(root.out.lines().anyMatch(l -> l.strip().equals(cmd) || l.strip().startsWith(cmd+" ")),cmd);
                var result = call(cmd,flag);
                assertEquals(0, result.code, cmd);
                assertTrue(result.err.isEmpty(), cmd);
                for (String term : List.of("用法",cmd,"stdout","stderr","退出码","UTF-8"))
                    assertTrue(result.out.contains(term), cmd+" "+term);
            }
        }
        assertTrue(call("verify","--help").out.contains("--summary"));
        assertTrue(call("jar-stats","--help").out.contains("--dependency"));
    }

    private void usage(String... args) {
        var result = call(args);
        assertEquals(2, result.code, Arrays.toString(args));
        assertEquals("",result.out);
        assertTrue(result.err.contains("--help"));
    }

    @Test void malformedArgumentsAreUsageFailuresBeforeDataAccess() {
        usage();
        usage("unknown","--help");
        for (var cmd : COMMANDS) if (!cmd.equals("history")) usage(cmd);
        usage("history","extra");
        usage("batch","dev","none","-");
        usage("test","none","not-a-db");
        usage("fit","--unknown");
        usage("verify","none","none","--summary");
        usage("verify","none","none","--summary","x","extra");
        usage("verify","none","none","4096","--summary","--summary","x");
        usage("verify","none","none","NaN");
        usage("jar-stats","none","--bad","x");
        usage("jar-stats","none","--dependency");
        usage("jar-stats","none","--compare","a","--compare","b");
        usage("jar-stats","none","--release","21","--release","21");
        for (var bad : List.of("7","27","abc","2147483648")) usage("jar-stats","none","--release",bad);
    }

    @Test void usageAndRuntimeErrorsPreserveVerificationDiagnostics() throws Exception {
        var model = dir.resolve("absent").toString();
        var path = dir.resolve("run.json");
        usage("verify",model,"none","0","--summary",path.toString());
        var previous = Files.readString(path);
        var state = json.readTree(previous);
        assertEquals("failed",state.path("execution").asText());
        assertEquals("input",state.path("failureStage").asText());
        var existing = call("verify",model,"none","4096","cache","--summary",path.toString());
        assertEquals(1,existing.code);
        assertTrue(existing.err.contains("已存在"));
        assertEquals(previous,Files.readString(path));
        var missing = call("verify",model,"none","4096",dir.resolve("cache").toString(),
                "--summary",dir.resolve("missing.json").toString());
        assertEquals(1,missing.code);
        assertTrue(missing.out.isEmpty());
        assertTrue(missing.err.contains("找不到文件") && missing.err.contains("verify --help"));
        assertFalse(Files.exists(dir.resolve("cache")));
    }

    @Test void validArchiveOptionsAndTypedErrorsKeepTheirChannels() throws Exception {
        Path archive = dir.resolve("合成 测试.jar");
        try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) { zip.finish(); }
        String file = archive.toString();
        var result = call("jar-stats",file,"--dependency",file,"--release","8","--dependency",file);
        assertEquals(0,result.code);
        assertEquals("",result.err);
        var report = json.readTree(result.out);
        assertEquals(8,report.path("release").asInt());
        assertEquals(2,report.path("dependencyHashes").size());
        var invalid = call("jar-stats",file,"--dependency",dir.resolve("absent.jar").toString());
        assertEquals(1,invalid.code);
        assertTrue(invalid.out.isEmpty());
        var diagnostic = json.readTree(invalid.err);
        assertEquals("inventory_error",diagnostic.path("kind").asText());
        assertEquals("dependency",diagnostic.path("role").asText());
        assertEquals("input_unreadable",diagnostic.path("reason").asText());
        assertEquals(1,invalid.err.lines().count());
    }

    @Test void embeddingApiPropagatesErrorsAndProcessApiChecksOutput() throws Exception {
        var out = new ByteArrayOutputStream();
        var err = new PrintStream(OutputStream.nullOutputStream());
        Main.run(new String[]{"--help"},out,err);
        assertTrue(out.toString(UTF_8).contains("SemanticAudit"));
        assertThrows(NoSuchFileException.class, () -> Main.run(
                new String[]{"fit",dir.resolve("absent").toString()}, out,err));
        var broken = new PrintStream(new OutputStream() {
            @Override public void write(int b) throws IOException { throw new IOException("unavailable"); }
        });
        assertEquals(1,Main.launch(new String[]{"--help"},broken,err));
    }
}
