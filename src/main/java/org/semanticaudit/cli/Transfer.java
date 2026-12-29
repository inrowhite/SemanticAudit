package org.semanticaudit.cli;

import java.util.*;
import org.semanticaudit.analysis.BusinessProtocol;
import org.semanticaudit.analysis.BusinessProtocol.Group;
import org.semanticaudit.cluster.RoleModel.Assignment;
import org.semanticaudit.ir.Facts;
import org.semanticaudit.ir.Facts.Unit;
import org.semanticaudit.mining.Associations;
import org.semanticaudit.semantic.Features.Mode;
import org.semanticaudit.semantic.FieldEmbedding;
import org.semanticaudit.verification.ProtocolVerifier.Proof;

// Synthetic counter benchmark. Gold labels and calibration stay outside this process.
final class Transfer {
    record Model(int version, int ir, String jdk, String train, SortedMap<String,String> sources,
                 List<Associations> baselines, SortedMap<String,BusinessProtocol.Model> variants) {}
    record Site(String group, String caller, String target, long line, long frequency, String status,
                String reason, String cluster, double score, Proof proof) {}
    record Report(int version, String modelHash, String train, String test, List<Site> sites,
                  SortedMap<String,SortedMap<String,Assignment>> roles) {}

    static Model fit(String snapshot, List<Unit> units) {
        var full = new BusinessProtocol(units, new FieldEmbedding(), true);
        var corpus = full.corpus();
        var variants = new TreeMap<String,BusinessProtocol.Model>();
        variants.put("EXACT", full.fit(Group.EXACT));
        variants.put("Proposed", full.fit(Group.ENHANCED));
        variants.put("NO_READ", full.fit(Group.NO_READ));
        variants.put("NO_DIRECTION", full.fit(Group.NO_DIRECTION));
        variants.put("NO_SUMMARY", new BusinessProtocol(units).fit(Group.ENHANCED));
        var raw = List.of(Mode.A, Mode.B, Mode.C).stream()
                .map(mode -> Associations.fit(corpus, mode, 3, 0.8)).toList();
        return new Model(1, Facts.VERSION, Runtime.version().toString(), snapshot, corpus.sources(), raw, variants);
    }

    private static void unordered(String name, Associations.Evaluation evaluation, List<Site> rows) {
        for (var r : evaluation.results()) {
            var a = evaluation.assignments().get(r.target());
            String reason = switch (r.status()) {
                case "unassigned" -> a.reason();
                case "unknown" -> "incomplete_transaction";
                case "no_rule" -> "no_rule";
                default -> null;
            };
            rows.add(new Site(name, r.caller(), r.target(), r.line(), r.trainingFrequency(),
                    r.status(), reason, a.cluster(), a.score(), null));
        }
    }

    static Report evaluate(Model model, String digest, String snapshot, List<Unit> units) {
        if (model.version() != 1 || model.ir() != Facts.VERSION || !Runtime.version().toString().equals(model.jdk()))
            throw new IllegalArgumentException("Incompatible transfer model");
        var full = new BusinessProtocol(units, new FieldEmbedding(), true);
        var corpus = full.corpus();
        if (!Collections.disjoint(model.sources().values(), corpus.sources().values()))
            throw new IllegalArgumentException("Identical source file in train and evaluation");
        var rows = new ArrayList<Site>();
        var roles = new TreeMap<String,SortedMap<String,Assignment>>();
        for (var a : model.baselines()) {
            var eval = a.evaluate(corpus);
            roles.put(eval.mode().name(), eval.assignments());
            unordered(eval.mode().name(), eval, rows);
        }
        for (var r : full.counterContract(model.baselines().getFirst().frequencies())) {
            rows.add(new Site("D", r.caller(), r.target(), r.line(), r.frequency(), r.status(),
                    r.status().equals("unknown") ? String.join(",", r.proof().gaps()) : r.reason(),
                    null, 1, r.proof()));
        }
        model.variants().forEach((name, variant) -> {
            var engine = name.equals("NO_SUMMARY") ? new BusinessProtocol(units) : full;
            var assignments = new TreeMap<String,Assignment>();
            for (var p : engine.predictRoles(variant))
                assignments.put(p.id(), new Assignment(p.cluster(), p.score(), p.reason()));
            roles.put(name, assignments);
            for (var r : engine.evaluate(variant)) {
                String reason = r.reason();
                if (r.status().equals("unknown")) reason = String.join(",", r.proof().gaps());
                rows.add(new Site(name, r.caller(), r.target(), r.line(), r.frequency(),
                        r.status(), reason, r.role(), r.similarity(), r.proof()));
            }
            if (name.equals("Proposed")) {
                roles.put("NO_VERIFY", assignments);
                unordered("NO_VERIFY", variant.associations().evaluate(corpus, assignments), rows);
            }
        });
        return new Report(1, digest, model.train(), snapshot, rows, roles);
    }
}
