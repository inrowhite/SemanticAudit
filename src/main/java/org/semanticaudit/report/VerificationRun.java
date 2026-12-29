package org.semanticaudit.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.semanticaudit.analysis.LockProtocol.Finding;
import org.semanticaudit.ir.Facts;
import org.semanticaudit.storage.ProofCache;

/** Count input coverage independently of predicted obligations and emitted JSONL rows. */
public final class VerificationRun implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final OutputStream summary;
    private final PrintStream err;
    private final Map<String,Object> data = new LinkedHashMap<>();
    private final Map<String,Integer> statuses = new TreeMap<>(), reasons = new TreeMap<>();
    private int written;
    private String stage = "input";

    public VerificationRun(PrintStream err, Path file) throws IOException {
        this.err = err;
        summary = file == null ? null : Files.newOutputStream(file, StandardOpenOption.CREATE_NEW);
        data.put("kind", "verification_run");
        data.put("version", 1);
        data.put("ir", Facts.VERSION);
        data.put("execution", "failed");
        data.put("coverage", "not_run");
    }

    public void input(List<Facts.Unit> units, String snapshot, String hash, int budget) {
        data.put("snapshot", snapshot);
        data.put("modelHash", hash);
        data.put("budget", budget);
        data.put("files", units.size());
        long diagnostics = units.stream().filter(u -> !u.problems().isEmpty()).count();
        data.put("diagnosticFiles", diagnostics);
        long calls = units.stream().mapToLong(u -> u.calls().size()).sum();
        long unresolved = units.stream().flatMap(u -> u.calls().stream()).filter(c -> c.target() == null).count();
        data.put("calls", calls);
        data.put("unresolvedCalls", unresolved);
        data.put("coverage", calls > 0 && calls == unresolved ? "all_unresolved"
                : diagnostics + unresolved > 0 ? "partial" : "complete");
        stage = "verification";
    }

    public void results(List<Finding> rows, ProofCache cache) {
        data.put("sites", rows.stream().filter(f -> f.mode().equals("D")).count());
        data.put("results", rows.size());
        data.put("cacheHits", cache.hits());
        data.put("cacheMisses", cache.misses());
        for (var row : rows) {
            statuses.merge(row.mode() + "/" + row.status(), 1, Integer::sum);
            if (row.reason() != null) reasons.merge(row.mode() + "/" + row.reason(), 1, Integer::sum);
            if (row.evidence() != null) for (var gap : row.evidence().gaps())
                reasons.merge(row.mode() + "/" + gap.replaceFirst("^L\\d+ ", ""), 1, Integer::sum);
        }
        data.put("statuses", statuses);
        data.put("reasons", reasons);
        if (data.get("coverage").equals("complete")) {
            if (rows.isEmpty()) data.put("coverage", "no_applicable_sites");
            else if (!reasons.isEmpty()) data.put("coverage", "partial");
        }
        stage = "output";
    }

    public void emitted() { written++; }

    public void finish() {
        data.put("execution", "completed");
        stage = null;
    }

    @Override public void close() throws IOException {
        data.put("emitted", written);
        if (stage != null) data.put("failureStage", stage);
        try (var sink = summary) {
            String line = JSON.writeValueAsString(data);
            err.println(line);
            if (sink != null) sink.write((line + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }
}
