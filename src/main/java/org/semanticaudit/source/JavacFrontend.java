package org.semanticaudit.source;

import com.sun.source.tree.*;
import com.sun.source.util.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.tools.*;
import org.semanticaudit.ir.Facts;
import org.semanticaudit.ir.Facts.*;

public final class JavacFrontend implements Frontend {
    private final List<Path> classpath;

    public JavacFrontend() { this(List.of()); }

    /** Explicit compile-time dependencies only. Never inherit the process classpath. */
    public JavacFrontend(List<Path> classpath) { this.classpath = List.copyOf(classpath); }
    // Keep the bytes used for hashing and parsing identical, even if files change.
    private static final class Input extends SimpleJavaFileObject {
        final String text;
        final String digest;
        final boolean invalidEncoding;

        Input(Path path, byte[] bytes) {
            super(path.toUri(), Kind.SOURCE);
            digest = Facts.digest(bytes);
            String decoded;
            try {
                decoded = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
            } catch (java.nio.charset.CharacterCodingException e) {
                decoded = null;
            }
            invalidEncoding = decoded == null;
            text = Objects.requireNonNullElse(decoded, "");
        }

        @Override public CharSequence getCharContent(boolean ignoreErrors) { return text; }
    }

    @Override public List<Unit> parse(Path root) throws IOException {
        root = root.toRealPath();
        var sources = new TreeMap<Path, byte[]>();
        try (var files = Files.walk(root)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".java"))
                    .filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)).sorted().toList()) {
                sources.put(p, Files.readAllBytes(p));
            }
        }
        return parseBatch(root, sources);
    }

    public List<Unit> parseBatch(Path root, SortedMap<Path,byte[]> sources) throws IOException {
        var inputs = new LinkedHashMap<java.net.URI, Input>();
        for (var entry : sources.entrySet()) {
            Path path = entry.getKey();
            if (!path.isAbsolute() || !path.normalize().equals(path) || !path.startsWith(root))
                throw new IOException("Invalid batch path");
            var input = new Input(path, entry.getValue());
            inputs.put(input.toUri(), input);
        }
        if (inputs.isEmpty()) throw new IOException("No Java source files");
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IOException("Full JDK required");
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var fm = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            fm.setLocationFromPaths(StandardLocation.CLASS_PATH, classpath);
            fm.setLocationFromPaths(StandardLocation.SOURCE_PATH, List.of());
            var task = (JavacTask) compiler.getTask(null, fm, diagnostics,
                    List.of("-proc:none", "-implicit:none", "-Xmaxerrs", "0"), null, inputs.values());
            var units = new ArrayList<CompilationUnitTree>();
            task.parse().forEach(units::add);
            task.analyze();
            var result = new ArrayList<Unit>();
            for (var unit : units) {
                var uri = unit.getSourceFile().toUri();
                String path = root.relativize(Path.of(uri)).toString().replace('\\', '/');
                var errors = diagnostics.getDiagnostics().stream()
                        .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                        .filter(d -> d.getSource() == null || uri.equals(d.getSource().toUri()))
                        .toList();
                var scanner = new FactScanner(task, unit, path, errors);
                Input input = inputs.get(uri);
                if (input.invalidEncoding) {
                    result.add(new Unit(path, input.digest, "", List.of(), List.of(), List.of(),
                            List.of(new Problem("invalid_utf8", -1, -1))));
                } else {
                    result.add(scanner.collect(input.digest));
                }
            }
            return List.copyOf(result);
        }
    }
}
