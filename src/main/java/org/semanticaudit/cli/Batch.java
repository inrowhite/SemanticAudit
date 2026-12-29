package org.semanticaudit.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import org.semanticaudit.ir.Facts;
import org.semanticaudit.source.Inventory;
import org.semanticaudit.source.JavacFrontend;
import org.semanticaudit.storage.ModuleCache;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Batch {
    private static final ObjectMapper JSON = new ObjectMapper();
    record Header(List<String> types, Inventory.Counts counts) {}
    record Stats(String snapshot, int modules, int groups, int hits, int parsed, Inventory.Counts counts,
                 long readMs, long lookupMs, long checksumUs, long decodeUs, long spoolReadUs, long parseMs, long writeMs, long totalMs) {}

    static void run(String[] args, OutputStream out, PrintStream err) throws Exception {
        if ((args.length != 4 && args.length != 5) || !Set.of("train","test").contains(args[1]))
            throw new IOException("Usage: batch <train|test> <modules> <cache.db|-> [dependencies.json]");
        var plan = SourcePlan.collect(Path.of(args[2]), args[1]);
        var root = plan.root();
        Path db = args[3].equals("-") ? null : Main.database(root, args[3]);
        Path spool = Files.createTempFile("semantic-audit-", ".jsonl");
        try (var cache = db == null ? null : new ModuleCache(db)) {
            new Batch().process(plan, args[1], args.length == 5 ? Path.of(args[4]) : null, cache, spool, out, err);
        } finally {
            Files.deleteIfExists(spool);
        }
    }

    private void process(SourcePlan plan, String split, Path manifest, ModuleCache cache, Path spool,
                         OutputStream out, PrintStream err) throws Exception {
        Path root = plan.root();
        long started = System.nanoTime();
        int hits = 0;
        long decode = 0, spoolRead = 0;
        long read = 0, lookup = 0, parse = 0, write = 0;
        var modules = new TreeMap<String,List<Path>>();
        for (Path p : plan.files()) {
            Path name = root.relativize(p);
            if (name.getNameCount() < 2) throw new IOException("Expected module directories");
            modules.computeIfAbsent(name.getName(0).toString(), k -> new ArrayList<>()).add(p);
        }
        if (modules.isEmpty()) throw new IOException("No Java modules");
        var inventory = new Inventory();
        var compiler = new JavacFrontend();
        var seen = new HashSet<String>();
        var hash = MessageDigest.getInstance("SHA-256");
        hash.update((Facts.VERSION + "\n" + Runtime.version() + "\n" + split).getBytes(UTF_8));
        var groups = ModulePlan.groups(modules, manifest);
        var ranges = new TreeMap<Path,Range>();
        String snapshot;
        try (var file = new RandomAccessFile(spool.toFile(), "rw")) {
            for (var group : groups) {
                long t = System.nanoTime();
                var sources = new TreeMap<Path,byte[]>();
                for (Path p : group.files()) sources.put(p, Files.readAllBytes(p));
                String key = ModuleCache.key(root, split, sources, group.graph());
                read += System.nanoTime() - t;
                t = System.nanoTime();
                byte[] data = cache == null ? null : cache.read(key);
                Header header;
                int start = 0;
                if (data != null) {
                    long headerStart = System.nanoTime();
                    while (start < data.length && data[start] != '\n') start++;
                    if (start == data.length) throw new IOException("Missing cache header");
                    header = JSON.readValue(data, 0, start, Header.class);
                    start++;
                    decode += System.nanoTime() - headerStart;
                    lookup += System.nanoTime() - t;
                    hits += group.graph().size();
                    t = System.nanoTime();
                } else {
                    lookup += System.nanoTime() - t;
                    t = System.nanoTime();
                    var units = compiler.parseBatch(root, sources);
                    parse += System.nanoTime() - t;
                    t = System.nanoTime();
                    var local = new Inventory();
                    var types = new ArrayList<String>();
                    for (var unit : units) {
                        if (!unit.problems().isEmpty())
                            throw new IOException("Module requires joint parsing or source correction: " + unit.path()
                                    + " " + unit.problems().getFirst().code());
                        for (var type : unit.types()) types.add(type.name());
                        local.accept(unit);
                    }
                    header = new Header(types, local.counts());
                    var buffer = new ByteArrayOutputStream();
                    if (cache != null) {
                        buffer.write(JSON.writeValueAsBytes(header));
                        buffer.write('\n');
                        start = buffer.size();
                    }
                    for (var unit : units) {
                        buffer.write(JSON.writeValueAsString(unit).getBytes(UTF_8));
                        buffer.write('\n');
                    }
                    data = buffer.toByteArray();
                    if (cache != null) cache.put(key, data);
                }
                if (header.counts().files() != sources.size() || header.counts().errors() != 0)
                    throw new IOException("Incomplete module " + group.graph().keySet());
                for (var type : header.types()) if (!seen.add(type))
                    throw new IOException("Duplicate type across modules: " + type);
                inventory.merge(header.counts());
                long base = file.getFilePointer() - start;
                file.write(data, start, data.length - start);
                int begin = start;
                for (Path path : sources.keySet()) {
                    int end = begin;
                    while (end < data.length && data[end] != '\n') end++;
                    if (end == data.length) throw new IOException("Incomplete cache record");
                    ranges.put(path, new Range(base + begin, end - begin));
                    begin = end + 1;
                }
                if (begin != data.length) throw new IOException("Unexpected cache records");
                write += System.nanoTime() - t;
            }
            long t = System.nanoTime();
            if (cache != null) cache.commit();
            for (var range : ranges.values()) {
                hash.update((byte) '\n');
                long before = System.nanoTime();
                var record = range.read(file);
                spoolRead += System.nanoTime() - before;
                hash.update(record);
            }
            snapshot = HexFormat.of().formatHex(hash.digest());
            byte[] prefix = ("{\"version\":" + Facts.VERSION + ",\"snapshot\":\"" + snapshot
                    + "\",\"split\":\"" + split + "\",\"unit\":").getBytes(UTF_8);
            var output = new BufferedOutputStream(out);
            for (var range : ranges.values()) {
                output.write(prefix);
                long before = System.nanoTime();
                var record = range.read(file);
                spoolRead += System.nanoTime() - before;
                output.write(record);
                output.write('}');
                output.write('\n');
            }
            output.flush();
            write += System.nanoTime() - t;
        }
        long ms = 1_000_000;
        err.println(JSON.writeValueAsString(new Stats(snapshot, modules.size(), groups.size(), hits, modules.size()-hits,
                inventory.counts(), read/ms, lookup/ms, cache == null ? 0 : cache.checksumNs()/1000,
                decode/1000, spoolRead/1000, parse/ms, write/ms, (System.nanoTime()-started)/ms)));
    }

    private record Range(long offset, int length) {
        byte[] read(RandomAccessFile file) throws IOException {
            byte[] bytes = new byte[length];
            file.seek(offset);
            file.readFully(bytes);
            return bytes;
        }
    }
}
