package org.semanticaudit.cli;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Freeze the complete path set before either frontend reads bytes or opens a cache. */
record SourcePlan(Path root, List<Path> files) {
    private static final Set<String> PARTS = Set.of("train", "test", "dev", "heldout", "holdout");

    private static void checkPath(Path path, String split, Set<String> parts) throws IOException {
        // Never infer a trusted boundary from the process working directory:
        // a caller can run "train ." from inside an evaluation split.
        int first = 0;
        int index = 0;
        for (Path component : path) {
            String name = component.toString().toLowerCase(Locale.ROOT);
            if (name.equals("oracle")) throw new IOException("Exclude oracle directories before extraction");
            if (path.isAbsolute() && name.equals("fixtures") && first == 0) first = index;
            index++;
        }
        for (int i = first; i < path.getNameCount(); i++) {
            String name = path.getName(i).toString().toLowerCase(Locale.ROOT);
            if (PARTS.contains(name)) {
                if (split.equals("train") != name.equals("train"))
                    throw new IOException("Source split mismatch: " + name + " cannot be used as " + split);
                parts.add(name);
                if (parts.size() > 1) throw new IOException("Mixed source splits: " + parts);
            }
        }
    }

    static SourcePlan collect(Path input, String split) throws IOException {
        var parts = new TreeSet<String>();
        Path root = input.toRealPath();
        if (!Files.isDirectory(root)) throw new IOException("Expected a source directory");
        checkPath(input.toAbsolutePath().normalize(), split, parts);
        checkPath(root, split, parts);
        var files = new ArrayList<Path>();
        try (var tree = Files.walk(root)) {
            for (var path : tree.sorted().toList()) {
                if (Files.isSymbolicLink(path) || !path.toRealPath().startsWith(root))
                    throw new IOException("Source link outside the explicit file plan");
                if (Files.isDirectory(path)) {
                    checkPath(root.relativize(path), split, parts);
                } else if (path.toString().endsWith(".java") && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    files.add(path);
                }
            }
        }
        if (files.isEmpty()) throw new IOException("No Java source files");
        return new SourcePlan(root, List.copyOf(files));
    }

    SortedMap<Path,byte[]> read() throws IOException {
        var sources = new TreeMap<Path,byte[]>();
        for (Path p : files) sources.put(p, Files.readAllBytes(p));
        return sources;
    }
}
