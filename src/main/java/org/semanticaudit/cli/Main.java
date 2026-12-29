package org.semanticaudit.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.semanticaudit.ir.Facts;
import org.semanticaudit.bytecode.JarInventory;
import org.semanticaudit.report.VerificationRun;
import org.semanticaudit.source.JavacFrontend;
import org.semanticaudit.storage.SnapshotStore;

public final class Main {
    public static void main(String[] args) {
        int status = launch(args, System.out, new PrintStream(System.err, true, StandardCharsets.UTF_8));
        if (status != 0) System.exit(status);
    }

    static int launch(String[] args, OutputStream out, PrintStream err) {
        try {
            run(args, out, err);
            if (out instanceof PrintStream stream && stream.checkError())
                throw new IOException("写入标准输出失败，请检查重定向目标");
            return 0;
        } catch (CommandHelp.Usage e) {
            err.println("SemanticAudit: " + e.getMessage() + "。请查看 " + CommandHelp.hint(args));
            return 2;
        } catch (JarInventory.InputFailure e) {
            err.println(e.diagnosticJson());
            return 1;
        } catch (Exception e) {
            err.println("SemanticAudit: " + CommandHelp.explain(e) + "。请核对输入并查看 " + CommandHelp.hint(args));
            return 1;
        }
    }

    static String snapshotId(String split, List<String> records) {
        String manifest = Facts.VERSION + "\n" + Runtime.version() + "\n" + split + "\n"
                + String.join("\n", records);
        return Facts.digest(manifest.getBytes(StandardCharsets.UTF_8));
    }

    static Path database(Path root, String name) throws IOException {
        Path db = Path.of(name).toAbsolutePath().normalize();
        if (!db.toString().endsWith(".db") || Files.isSymbolicLink(db)
                || db.getParent().toRealPath().startsWith(root)) {
            throw new IOException("Use a .db file outside the input tree in an existing directory");
        }
        return db;
    }

    public static void run(String[] args, OutputStream out, PrintStream err) throws Exception {
        if (CommandHelp.show(args, out)) return;
        CommandHelp.validate(args);
        if (args[0].equals("verify")) {
            try {
                CommandHelp.validateBudget(args);
            } catch (CommandHelp.Usage invalid) {
                // Preserve the P19 failure record even when the budget is rejected before loading input.
                int last = args.length - 1;
                var summary = args[last-1].equals("--summary") ? Path.of(args[last]) : null;
                new VerificationRun(err, summary).close();
                throw invalid;
            }
        }
        if (args[0].equals("jar-stats")) {
            var libraries = new ArrayList<Path>();
            Path compare = null;
            int release = 21;
            for (int i = 2; i < args.length; i += 2) {
                switch (args[i]) {
                    case "--dependency" -> libraries.add(Path.of(args[i+1]));
                    case "--release" -> release = Integer.parseInt(args[i+1]);
                    case "--compare" -> compare = Path.of(args[i+1]);
                }
            }
            var source = compare == null ? null : Experiment.sourceStructure(compare);
            var report = JarInventory.scan(Path.of(args[1]),libraries,source,JarInventory.Limits.DEFAULT,release);
            out.write(new ObjectMapper().writeValueAsBytes(report));
            out.write('\n');
            out.flush();
            return;
        }
        if (args[0].equals("report")) {
            org.semanticaudit.report.RunReport.write(Arrays.stream(args).skip(1).map(Path::of).toList(), out);
            return;
        }
        if (args[0].equals("batch")) {
            Batch.run(args, out, err);
            return;
        }
        if (args[0].equals("history")) {
            History.run(out);
            return;
        }
        if (args[0].equals("web-pilot")) {
            var jars = Arrays.stream(args).skip(1).map(Path::of).toList();
            if (jars.stream().anyMatch(p -> !Files.isRegularFile(p) || !p.toString().endsWith(".jar")))
                throw new IOException("Expected the web fixture dependencies");
            var units = new JavacFrontend(jars).parse(Path.of("fixtures/web/src"));
            if (units.size() != 1) throw new IOException("Expected a single pilot source file");
            var report = new org.semanticaudit.framework.PrintPilot(units.getFirst()).report();
            out.write(new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsBytes(report));
            out.flush();
            return;
        }
        if (!Set.of("train", "test").contains(args[0])) {
            Experiment.run(args, out, err);
            return;
        }
        var plan = SourcePlan.collect(Path.of(args[1]), args[0]);
        Path root = plan.root();
        Path db = database(root, args[2]);

        var units = new JavacFrontend().parseBatch(root, plan.read());
        var json = new ObjectMapper();
        List<String> records = new ArrayList<>();
        int errors = 0;
        for (var unit : units) {
            records.add(json.writeValueAsString(unit));
            errors += unit.problems().size();
        }
        String id = snapshotId(args[0], records);
        new SnapshotStore().save(db, id, args[0], records);
        for (String record : records) {
            var row = json.createObjectNode();
            row.put("version", Facts.VERSION).put("snapshot", id).put("split", args[0]);
            row.set("unit", json.readTree(record));
            out.write(json.writeValueAsBytes(row));
            out.write('\n');
        }
        out.flush();
        err.printf("snapshot=%s files=%d compilerErrors=%d%n", id, units.size(), errors);
    }
}
