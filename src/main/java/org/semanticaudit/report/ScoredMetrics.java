package org.semanticaudit.report;

import com.fasterxml.jackson.databind.*;
import java.io.IOException;
import java.util.*;
import static org.semanticaudit.report.RunReport.*;

/** Only explicit post-prediction scoring records enter these denominators. */
final class ScoredMetrics {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> LABELS = Set.of("positive","negative","unknown");

    private record Matrix(long tp, long fp, long tn, long fn) {
        long total() { return tp + fp + tn + fn; }
        Double precision() { return ratio(tp,tp+fp); }
        Double recall() { return ratio(tp,tp+fn); }
        Double f1() { return ratio(2*tp,2*tp+fp+fn); }
        JsonNode json() {
            return JSON.valueToTree(new Rates(tp,fp,tn,fn,precision(),recall(),f1(),ratio(fp,fp+tn)));
        }
    }
    private record Rates(long tp, long fp, long tn, long fn, Double precision, Double recall, Double f1, Double fpr) {}
    private static Double ratio(long n, long d) { return d == 0 ? null : (double)n/d; }

    private static final class Score {
        final Map<String,Integer> reasons = new TreeMap<>();
        long tp,fp,tn,fn,skipPositive,skipNegative,unknown,unknownDecided;
        void observe(JsonNode row) throws IOException {
            String label = text(row,"truth"), decision = text(row,"decision");
            require(LABELS.contains(label) && LABELS.contains(decision),"Invalid label or decision");
            if (label.equals("unknown")) {
                unknown++;
                if (!decision.equals("unknown")) unknownDecided++;
            } else if (decision.equals("unknown")) {
                if (label.equals("positive")) skipPositive++; else skipNegative++;
                String reason = row.path("reason").asText("");
                reasons.merge(reason.isBlank() ? "unspecified" : reason,1,Integer::sum);
            } else if (decision.equals("positive")) {
                if (label.equals("positive")) tp++; else fp++;
            } else if (label.equals("negative")) tn++; else fn++;
        }

        Matrix decided() { return new Matrix(tp,fp,tn,fn); }
        Matrix overall() { return new Matrix(tp,fp,tn+skipNegative,fn+skipPositive); }
        JsonNode json(String group, String unit) {
            var result = JSON.createObjectNode();
            result.put("group",group).put("unit",unit).put("known",overall().total())
                    .put("unknownLabels",unknown).put("unknownDecided",unknownDecided)
                    .put("decided",decided().total()).put("abstained",skipPositive+skipNegative)
                    .put("skipPositive",skipPositive).put("skipNegative",skipNegative)
                    .put("coverage",ratio(decided().total(),overall().total()));
            result.set("abstentionReasons",JSON.valueToTree(reasons));
            result.set("decidedOnly",decided().json());
            result.set("endToEnd",overall().json());
            return result;
        }
    }

    static List<JsonNode> sites(JsonNode node, boolean transfer) throws IOException {
        require("site".equals(text(node,"unit")), "Expected site scoring input");
        hash(node,"modelHash");
        hash(node,"predictionHash");
        var result = new ArrayList<JsonNode>();
        var scores = new TreeMap<String,Score>();
        var seen = new HashSet<List<String>>();
        var labels = new HashMap<String,String>();
        for (var row : array(node,"rows")) {
            String group = text(row,"group"), key = text(row,"id"), truth = text(row,"truth");
            require(seen.add(List.of(group,key)), "Duplicate scored site");
            require(labels.computeIfAbsent(key,k -> truth).equals(truth),"Conflicting labels for the same site");
            scores.computeIfAbsent(group,k -> new Score()).observe(row);
        }
        var expected = transfer ? Set.of("A","B","C","D","EXACT","Proposed","NO_VERIFY","NO_READ","NO_DIRECTION","NO_SUMMARY")
                : Set.of("RAW","BOUND","CONSENSUS","STRICT");
        require(scores.keySet().equals(expected), "Incomplete strategy set");
        for (var e : scores.entrySet()) {
            var s = e.getValue();
            require(s.overall().total() == (transfer ? 252 : 28) && s.unknown == (transfer ? 36 : 2)
                    && s.overall().tp() + s.overall().fn() == (transfer ? 144 : 10)
                    && labels.size() == s.overall().total() + s.unknown,"Unexpected frozen site population");
            result.add(s.json(e.getKey(),"site"));
        }
        var groups = new HashSet<String>();
        for (var r : array(node,"roles")) {
            int total = number(r,"total"), assigned = number(r,"assigned"), correct = number(r,"correct");
            String group = text(r,"group");
            require(groups.add(group) && expected.contains(group) && !group.equals("D")
                    && total == 72 && assigned <= total && correct <= assigned,"Invalid role counts");
            result.add(JSON.createObjectNode().put("unit","method_role").put("group",group)
                    .put("correct",correct).put("wrong",assigned-correct).put("abstained",total-assigned)
                    .put("coverage",ratio(assigned,total)).put("decidedAccuracy",ratio(correct,assigned))
                    .put("overallAccuracy",ratio(correct,total)));
        }
        require(groups.size() == (transfer ? 9 : 0),"Missing role evidence");
        var rules = object(node,"rules");
        var names = new TreeSet<String>();
        rules.fieldNames().forEachRemaining(names::add);
        require(names.equals(transfer ? groups : Set.of("shared")),"Missing rule evidence");
        for (String group : names) {
            var items = array(rules,group);
            for (var rule : items) {
                long eligible = number(rule,"eligible");
                require(eligible == (long)number(rule,"support")+number(rule,"violations")+number(rule,"unknown")
                        && rule.path("accepted").isBoolean(), "Inconsistent rule counts");
            }
            var row = JSON.createObjectNode().put("unit","rule").put("group",group).put("count",items.size());
            row.set("supportByRule",items);
            result.add(row);
        }
        return result;
    }

    private static void close(JsonNode row, String key, Double expected) throws IOException {
        JsonNode actual = row.path(key);
        require(expected == null ? actual.isNull() : actual.isNumber() && Math.abs(actual.asDouble()-expected)<1e-9,
                "Metric mismatch: " + key);
    }

    static List<JsonNode> pairs(JsonNode node) throws IOException {
        require("method_pair".equals(text(node,"unit")) && "SameDirection".equals(text(node,"scope"))
                && number(node,"total")==56 && number(node,"positives")==8 && number(node,"unknownLabels")==0,
                "Unexpected P17 population");
        hash(node,"scoredHash");
        var names = new HashSet<String>();
        var metrics = new ArrayList<JsonNode>();
        for (var row : array(node,"scores")) {
            String rule = text(row,"rule");
            require(names.add(rule),"Duplicate P17 strategy");
            var s = new Score();
            s.tp=number(row,"tp"); s.fp=number(row,"fp"); s.tn=number(row,"tn"); s.fn=number(row,"fn");
            s.skipPositive=number(row,"skipPositive"); s.skipNegative=number(row,"skipNegative");
            var reasons = object(row,"abstentionReasons");
            for (var entry : reasons.properties()) s.reasons.put(entry.getKey(),number(reasons,entry.getKey()));
            var d = s.decided();
            var all = s.overall();
            require(all.total()==56 && all.tp+all.fn==8 && number(row,"decided")==d.total()
                    && number(row,"endToEndFn")==all.fn && number(row,"endToEndTn")==all.tn
                    && s.reasons.values().stream().mapToLong(i->i).sum()==56-d.total(),"P17 count mismatch");
            close(row,"coverage",ratio(d.total(),56));
            close(row,"decidedPrecision",d.precision());
            close(row,"decidedRecall",d.recall());
            close(row,"decidedF1",d.f1());
            close(row,"overallRecall",all.recall());
            close(row,"endToEndF1",all.f1());
            metrics.add(s.json(rule,"method_pair"));
        }
        require(names.equals(Set.of("Exact","Shape","Fallback","Context","Consensus")),"Incomplete P17 strategy set");
        return metrics;
    }
}
