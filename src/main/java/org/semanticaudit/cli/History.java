package org.semanticaudit.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.semanticaudit.ir.Facts;
import org.semanticaudit.source.Inventory;
import org.semanticaudit.source.JavacFrontend;

// Replay published source archives for frontend coverage only. No archive extraction or execution.
final class History {
    record Snapshot(String artifact, String sha256, int ir, String jdk, Inventory.Counts counts,
                    int added, int changed, int removed, long parseMs) {}

    static void run(OutputStream out) throws IOException {
        var mapper = new ObjectMapper();
        var previous = new TreeMap<String,String>();
        Path root = Path.of(".semantic-audit/history").toRealPath();
        for (var row : Files.readAllLines(Path.of("experiments/history.csv")).stream().skip(1).toList()) {
            var columns = row.split(",");
            if (columns.length != 2 || !columns[0].matches("3[.]1[24][.]0")) throw new IOException("Invalid release");
            var file = "commons-lang3-" + columns[0] + "-sources.jar";
            byte[] archive = Files.readAllBytes(root.resolve(file));
            String hash = Facts.digest(archive);
            if (!hash.equalsIgnoreCase(columns[1])) throw new IOException("Archive checksum mismatch: " + file);
            var sources = new TreeMap<Path,byte[]>();
            try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
                for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                    if (!e.getName().startsWith("org/") || !e.getName().endsWith(".java")) continue;
                    var path = root.resolve(e.getName()).normalize();
                    if (!path.startsWith(root) || sources.put(path, zip.readAllBytes()) != null)
                        throw new IOException("Invalid source entry");
                }
            }
            long start = System.nanoTime();
            var units = new JavacFrontend().parseBatch(root, sources);
            long ms = (System.nanoTime()-start)/1_000_000;
            if (units.size() != sources.size()) throw new IOException("Incomplete release");
            var counts = new Inventory();
            var current = new TreeMap<String,String>();
            int added = 0, changed = 0;
            for (var unit : units) {
                counts.accept(unit);
                current.put(unit.path(), unit.sha256());
                if (!previous.containsKey(unit.path())) added++;
                else if (!previous.get(unit.path()).equals(unit.sha256())) changed++;
            }
            int removed = previous.size() - current.size() + added;
            var summary = new Snapshot(file, hash, Facts.VERSION, Runtime.version().toString(),
                    counts.counts(), added, changed, removed, ms);
            out.write(mapper.writeValueAsBytes(summary));
            out.write('\n');
            previous = current;
        }
        out.flush();
    }
}
