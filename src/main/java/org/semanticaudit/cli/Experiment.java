package org.semanticaudit.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.semanticaudit.ir.Facts;
import org.semanticaudit.mining.Associations;
import org.semanticaudit.semantic.Corpus;
import org.semanticaudit.semantic.Features.Mode;
import org.semanticaudit.semantic.TableEmbedding;
import org.semanticaudit.analysis.LockProtocol;
import org.semanticaudit.analysis.Reliability;
import org.semanticaudit.analysis.BusinessProtocol;
import org.semanticaudit.storage.ProofCache;
import org.semanticaudit.report.VerificationRun;

public final class Experiment {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int VERSION = 3;
    private record Row(int version, String snapshot, String split, Facts.Unit unit) {}
    private record Input(String snapshot, Corpus corpus, List<Facts.Unit> units) {}
    public record Model(int version, int ir, String jdk, String trainSnapshot,
                        Corpus training, List<Associations> baselines, List<LockProtocol.Rule> protocols) {}
    public record Report(int version, String modelHash, String trainSnapshot, String testSnapshot,
                         Corpus evaluation, List<Associations.Evaluation> baselines) {}
    public record BusinessModel(int version, int ir, String jdk, String trainSnapshot,
                                SortedMap<String,String> sources, List<BusinessProtocol.Model> groups) {}
    public record BusinessReport(int version, String modelHash, String trainSnapshot, String testSnapshot,
                                 List<BusinessProtocol.Finding> results, List<BusinessProtocol.RolePrediction> roles) {}

    static org.semanticaudit.ir.Structure sourceStructure(Path snapshot) throws IOException {
        return org.semanticaudit.ir.Structure.source(read(snapshot,"test").units());
    }

    private static Input read(Path file, String split) throws IOException {
        var units = new ArrayList<Facts.Unit>();
        String id = null;
        var paths = new HashSet<String>();
        try (var reader = Files.newBufferedReader(file)) {
            for (String line; (line = reader.readLine()) != null;) {
                var row = JSON.readValue(line, Row.class);
                if (row.version() != Facts.VERSION || !split.equals(row.split())
                        || row.snapshot() == null || id != null && !id.equals(row.snapshot()))
                    throw new IOException("Expected one " + split + " snapshot of IR v" + Facts.VERSION);
                id = row.snapshot();
                if (split.equals("train") && !row.unit().problems().isEmpty())
                    throw new IOException("Training requires clean input: " + row.unit().path());
                if (!paths.add(row.unit().path())) throw new IOException("Duplicate unit");
                units.add(row.unit());
            }
        }
        if (units.isEmpty()) throw new IOException("Empty snapshot");
        var records = new ArrayList<String>();
        for (var unit : units) records.add(JSON.writeValueAsString(unit));
        if (!Main.snapshotId(split, records).equals(id))
            throw new IOException("Snapshot incomplete, modified, or produced with another JDK");
        return new Input(id, Corpus.extract(units), units);
    }

    private static Associations semantic(List<Associations> groups) {
        return groups.stream().filter(g -> g.roles().mode() == Mode.C).findFirst().orElseThrow();
    }

    static void run(String[] args, OutputStream out, PrintStream err) throws IOException {
        if (!args[0].equals("verify")) {
            execute(args, out, err, null);
            return;
        }
        Path path = null;
        if (args.length >= 5 && args[args.length - 2].equals("--summary")) {
            path = Path.of(args[args.length - 1]);
            args = Arrays.copyOf(args, args.length - 2);
        }
        try (var run = new VerificationRun(err, path)) {
            execute(args, out, err, run);
        }
    }

    private static void execute(String[] args, OutputStream out, PrintStream err, VerificationRun run) throws IOException {
        Object result;
        if (args.length == 3 && args[0].equals("counter-compare")) {
            var test = read(Path.of(args[1]),"test");
            result = org.semanticaudit.bytecode.JarInventory.compareCounters(Path.of(args[2]),test.snapshot(),
                    org.semanticaudit.semantic.CounterBehavior.source(test.units()));
        } else if (args.length == 2 && args[0].equals("reliability-fit")) {
            var train = read(Path.of(args[1]), "train");
            result = Reliability.fit(train.snapshot(), train.units());
        } else if (args.length == 3 && args[0].equals("reliability-evaluate")) {
            var bytes = Files.readAllBytes(Path.of(args[1]));
            var frozen = JSON.readValue(bytes, Reliability.Frozen.class);
            var test = read(Path.of(args[2]), "test");
            result = Reliability.evaluate(frozen, Facts.digest(bytes), test.snapshot(), test.units());
        } else if (args.length == 2 && args[0].equals("transfer-fit")) {
            var train = read(Path.of(args[1]), "train");
            result = Transfer.fit(train.snapshot(), train.units());
        } else if (args.length == 3 && args[0].equals("transfer-evaluate")) {
            var bytes = Files.readAllBytes(Path.of(args[1]));
            var model = JSON.readValue(bytes, Transfer.Model.class);
            var test = read(Path.of(args[2]), "test");
            result = Transfer.evaluate(model, Facts.digest(bytes), test.snapshot(), test.units());
        } else if ((args.length == 2 || args.length == 3) && args[0].equals("business-fit")) {
            var train = read(Path.of(args[1]), "train");
            var experiment = args.length == 2 ? new BusinessProtocol(train.units())
                    : new BusinessProtocol(train.units(), new TableEmbedding(Path.of(args[2])));
            result = new BusinessModel(2, Facts.VERSION, Runtime.version().toString(), train.snapshot(),
                    train.corpus().sources(), Arrays.stream(BusinessProtocol.Group.values()).map(experiment::fit).toList());
        } else if ((args.length == 3 || args.length == 4) && args[0].equals("business-evaluate")) {
            byte[] bytes = Files.readAllBytes(Path.of(args[1]));
            var model = JSON.readValue(bytes, BusinessModel.class);
            if (model.version() != 2 || model.ir() != Facts.VERSION
                    || !Runtime.version().toString().equals(model.jdk()))
                throw new IOException("Incompatible business model");
            var test = read(Path.of(args[2]), "test");
            if (!Collections.disjoint(new HashSet<>(model.sources().values()), test.corpus().sources().values()))
                throw new IOException("Identical source file in train and test");
            var experiment = args.length == 3 ? new BusinessProtocol(test.units())
                    : new BusinessProtocol(test.units(), new TableEmbedding(Path.of(args[3])));
            result = new BusinessReport(2, Facts.digest(bytes), model.trainSnapshot(), test.snapshot(),
                    model.groups().stream().flatMap(g -> experiment.evaluate(g).stream()).toList(),
                    model.groups().stream().flatMap(g -> experiment.predictRoles(g).stream()).toList());
        } else if (args.length == 2 && args[0].equals("fit")) {
            var train = read(Path.of(args[1]), "train");
            var baselines = java.util.stream.Stream.of(Mode.A, Mode.B, Mode.C)
                    .map(m -> Associations.fit(train.corpus(), m, 3, 0.8)).toList();
            result = new Model(VERSION, Facts.VERSION, Runtime.version().toString(),
                    train.snapshot(), train.corpus(), baselines,
                    LockProtocol.mine(train.units(), train.corpus(), semantic(baselines)));
        } else if (args.length == 3 && args[0].equals("evaluate")
                || args.length >= 3 && args.length <= 5 && args[0].equals("verify")) {
            byte[] bytes = Files.readAllBytes(Path.of(args[1]));
            var model = JSON.readValue(bytes, Model.class);
            if (model.version() != VERSION || model.ir() != Facts.VERSION
                    || !Runtime.version().toString().equals(model.jdk()))
                throw new IOException("Incompatible model, regenerate with fit");
            var test = read(Path.of(args[2]), "test");
            var seen = new HashSet<>(model.training().sources().values());
            if (!Collections.disjoint(seen, test.corpus().sources().values()))
                throw new IOException("Identical source file in train and test");
            if (args[0].equals("verify")) {
                int budget = args.length > 3 ? Integer.parseInt(args[3]) : LockProtocol.DEFAULT_BUDGET;
                if (budget < 1) throw new IOException("Expected a positive node budget");
                String hash = Facts.digest(bytes);
                run.input(test.units(), test.snapshot(), hash, budget);
                var cache = new ProofCache(args.length == 5 ? Path.of(args[4]) : null);
                var rows = LockProtocol.verify(test.units(), test.corpus(), semantic(model.baselines()),
                        model.protocols(), budget, cache);
                run.results(rows, cache);
                for (var finding : rows) {
                    com.fasterxml.jackson.databind.node.ObjectNode json = JSON.valueToTree(finding);
                    json.put("version", 1).put("kind", "lock_release_obligation")
                            .put("expectedRows", rows.size())
                            .put("budget", budget).put("modelHash", hash).put("snapshot", test.snapshot())
                            .put("contract", "Release the same lock on every modeled exit after successful acquisition")
                            .put("limits", "Explicit exits only; valid locks and local ownership assumed");
                    if (finding.status().equals("witnessed_deviation")) {
                        json.put("review", "pending").put("possibleFalsePositive", "Ownership transferred by convention")
                                .put("suggestion", "Check ownership transfer before adding a finally release");
                    }
                    out.write(JSON.writeValueAsBytes(json));
                    out.write('\n');
                    if (out instanceof PrintStream stream && stream.checkError())
                        throw new IOException("Verification output stream failed");
                    run.emitted();
                }
                out.flush();
                if (out instanceof PrintStream stream && stream.checkError())
                    throw new IOException("Verification output stream failed");
                run.finish();
                err.printf("results=%d cacheHits=%d cacheMisses=%d%n", rows.size(), cache.hits(), cache.misses());
                return;
            }
            result = new Report(VERSION, Facts.digest(bytes), model.trainSnapshot(), test.snapshot(),
                    test.corpus(), model.baselines().stream().map(b -> b.evaluate(test.corpus())).toList());
        } else throw new IOException("Usage: counter-compare <test.jsonl> <fixture.jar> | reliability-fit <train.jsonl> | reliability-evaluate <model.json> <test.jsonl> "
                + "| transfer-fit <train.jsonl> | transfer-evaluate <model.json> <test.jsonl> "
                + "| fit <train.jsonl> | evaluate <model.json> <test.jsonl> | verify <model.json> <test.jsonl> [budget [cache-dir]] | business-fit <train.jsonl> [vectors.json] | business-evaluate <model.json> <test.jsonl> [vectors.json]");
        out.write(JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(result));
        out.write('\n');
        out.flush();
    }
}
