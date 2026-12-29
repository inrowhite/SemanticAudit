package org.semanticaudit.report;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

// Each artifact has its own denominator. Never sum predictions across strategies.
public final class RunReport {
    private static final ObjectMapper JSON = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    public record Artifact(String file, String sha256, String kind, SortedMap<String,SortedMap<String,Integer>> counts,
                           List<JsonNode> measurements, int inputVersion, String execution, String coverage) {}
    public record Summary(int version, List<Artifact> artifacts) {}

    private final SortedMap<String,SortedMap<String,Integer>> counts = new TreeMap<>();
    private final List<JsonNode> measures = new ArrayList<>();
    private final Set<String> ids = new HashSet<>();
    private final Map<List<String>,Set<String>> sites = new HashMap<>();
    private String type, signature;
    private int version, expectedRows = -1;
    private String execution = "completed", coverage = "not_measured";

    static void require(boolean ok, String reason) throws IOException {
        if (!ok) throw new IOException(reason);
    }
    static JsonNode array(JsonNode n, String key) throws IOException {
        require(n.path(key).isArray(),"Expected array: "+key);
        return n.get(key);
    }
    static JsonNode object(JsonNode n, String key) throws IOException {
        require(n.path(key).isObject(),"Expected object: "+key);
        return n.get(key);
    }
    static String text(JsonNode n, String key) throws IOException {
        require(n.path(key).isTextual() && !n.get(key).textValue().isBlank(),"Missing text: "+key);
        return n.get(key).textValue();
    }
    static void hash(JsonNode n, String key) throws IOException {
        require(text(n,key).matches("[0-9a-fA-F]{64}"),"Invalid digest: "+key);
    }
    static int number(JsonNode n, String key) throws IOException {
        var v=n.path(key);
        require(v.isIntegralNumber() && v.canConvertToInt() && v.intValue()>=0,"Invalid count: "+key);
        return v.intValue();
    }

    private void count(String group, String status) throws IOException {
        require(!group.isBlank() && !status.isBlank(),"Missing group or status");
        counts.computeIfAbsent(group,k->new TreeMap<>()).merge(status,1,Integer::sum);
    }
    private void verdict(String group, JsonNode row, String proof) throws IOException {
        String status = text(row,"status");
        count(group,status);
        if (row.path("reason").isTextual() && !row.get("reason").asText().isBlank())
            count("reason/"+group,row.get("reason").asText());
        else for (var gap:row.path(proof).path("gaps")) count("reason/"+group,gap.asText());
    }

    private String kind(JsonNode n) throws IOException {
        if(n.has("artifact") && n.has("counts")) return "history";
        if(n.has("Jar") && n.has("Results")) return "scale";
        if(n.has("Archives") && n.has("Checks")) return "p18";
        if(n.has("mode") && n.has("evidence")) return "lock";
        if(n.has("results") && n.has("roles")) return "business";
        if(n.has("cases") && n.has("incompleteProfile")) return "web";
        if(n.has("sites") && n.has("roles")) return "p9";
        if(n.has("methods") && n.has("modelHash")) return "p10";
        if(n.has("baselines") && n.has("evaluation")) return "evaluation";
        if(Set.of("p9_scores","p10_scores","p17","verification_run").contains(n.path("kind").asText()))
            return text(n,"kind");
        throw new IOException("Unrecognized report schema; use scores.json for scored experiments");
    }

    private void lock(JsonNode n) throws IOException {
        String mode=text(n,"mode");
        require(Set.of("D","Proposed").contains(mode),"Unknown verification mode");
        if(n.has("snapshot") || n.has("modelHash") || n.has("kind")) {
            hash(n,"snapshot"); hash(n,"modelHash");
            require("lock_release_obligation".equals(text(n,"kind")) && number(n,"budget")>0,"Bad lock contract");
            String current=n.get("snapshot")+"/"+n.get("modelHash")+"/"+n.get("budget");
            if(signature==null) signature=current;
            require(signature.equals(current),"Mixed lock runs");
            if(n.has("expectedRows")) {
                int total=number(n,"expectedRows");
                if(expectedRows<0) expectedRows=total;
                require(total==expectedRows,"Mixed lock row counts");
            }
        }
        List<String> id = n.has("caller") ? List.of(text(n,"file"),text(n,"caller"),
                ""+number(n,"line"),""+number(n,"column")) : List.of("legacy");
        require(sites.computeIfAbsent(id,k->new HashSet<>()).add(mode),"Duplicate lock site");
        verdict(mode,n,"evidence");
    }

    private void verification(JsonNode n) throws IOException {
        execution=text(n,"execution");
        coverage=text(n,"coverage");
        require(number(n,"ir")==8 && Set.of("completed","failed").contains(execution)
                && Set.of("complete","partial","no_applicable_sites","all_unresolved","not_run").contains(coverage),
                "Invalid verification state");
        int emitted=number(n,"emitted");
        if(execution.equals("failed")) text(n,"failureStage");
        if(execution.equals("completed") || n.has("results")) {
            hash(n,"modelHash"); hash(n,"snapshot");
            int rows=number(n,"results"), sites=number(n,"sites");
            long direct=0, proposed=0;
            for(var e:object(n,"statuses").properties()) {
                require(e.getKey().matches("(D|Proposed)/(unknown|abstained|satisfied|witnessed_deviation)"),"Unexpected verification status");
                int count=number(n.get("statuses"),e.getKey());
                if(e.getKey().startsWith("D/")) direct+=count; else proposed+=count;
            }
            int unresolved=number(n,"unresolvedCalls"), calls=number(n,"calls");
            require(rows==sites*2L && direct==sites && proposed==sites && emitted<=rows && (!execution.equals("completed") || emitted==rows)
                    && number(n,"diagnosticFiles")<=number(n,"files") && number(n,"unresolvedCalls")<=number(n,"calls")
                    && (!coverage.equals("no_applicable_sites") || sites==0 && unresolved==0 && number(n,"diagnosticFiles")==0)
                    && (coverage.equals("all_unresolved") == (calls>0 && unresolved==calls)) && sites<=calls-unresolved
                    && (!coverage.equals("complete") || unresolved==0 && number(n,"diagnosticFiles")==0 && sites>0)
                    && !coverage.equals("not_run"),"Inconsistent verification counts");
        }
        measures.add(n);
    }

    private void accept(JsonNode n) throws IOException {
        String current=kind(n);
        int v=switch(current) {
            case "history" -> number(n,"ir");
            case "p18" -> number(n,"Version");
            case "scale" -> n.has("Version") ? number(n,"Version") : 1;
            default -> number(n,"version");
        };
        require(switch(current){
            case "history" -> v>=5 && v<=8;
            case "p18" -> v==1 || v==2;
            case "business" -> v==2;
            case "evaluation" -> v==3;
            default -> v==1;
        },"Unsupported "+current+" version "+v);
        require(type==null || (type.equals(current) && version==v && Set.of("lock","history").contains(type)),
                "Mixed versions, kinds or repeated report");
        type=current;
        version=v;
        switch(type) {
            case "lock" -> lock(n);
            case "verification_run" -> verification(n);
            case "history" -> {
                require(ids.add(text(n,"artifact")),"Duplicate history artifact");
                object(n,"counts"); measures.add(n);
            }
            case "scale" -> array(n,"Results").forEach(measures::add);
            case "web" -> {
                for(var r:object(n,"cases")) count("configured",text(r,"status"));
                count("incomplete",text(n.get("incompleteProfile"),"status"));
            }
            case "business" -> {
                for(var row:array(n,"results")) verdict("site/"+text(row,"group"),row,"proof");
                for(var r:array(n,"roles")) count("role/"+text(r,"group"),text(r,"reason"));
            }
            case "evaluation" -> {
                for(var b:array(n,"baselines")) for(var row:array(b,"results"))
                    verdict("site/"+text(b,"mode"),row,"proof");
            }
            case "p9" -> {
                hash(n,"modelHash"); hash(n,"train"); hash(n,"test");
                for(var row:array(n,"sites")) {
                    String group=text(row,"group");
                    require(ids.add(group+"/"+text(row,"caller")+"/"+text(row,"target")+"/"+number(row,"line")),
                            "Duplicate transfer site");
                    verdict("site/"+group,row,"proof");
                }
                for(var group:object(n,"roles").properties()) {
                    require(group.getValue().isObject(),"Invalid assignment table");
                    for(var role:group.getValue()) count("role/"+group.getKey(),text(role,"reason"));
                }
            }
            case "p10" -> {
                hash(n,"modelHash"); hash(n,"train"); hash(n,"test");
                for(var method:array(n,"methods")) {
                    String group=text(method,"group");
                    require(ids.add(group+"/"+text(method,"caller")),"Duplicate method");
                    count("method/"+group,text(method,"status"));
                    var offsets=new HashSet<Integer>();
                    for(var r:array(method,"obligations")) {
                        require(offsets.add(number(r,"offset")),"Duplicate obligation");
                        verdict("site/"+group,r,"proof");
                    }
                }
            }
            case "p18" -> {
                var report=ArchiveCoverage.validate(n);
                measures.add(report);
                execution=text(report,"execution");
                var c=report.get("coverage");
                int requested=number(n,"Requested");
                coverage=number(c,"Counted")==requested ? "complete" : number(c,"Failed")==requested ? "failed"
                        : number(c,"NoParsedClasses")==requested ? "no_parsed_classes" : "partial";
                for(var row:n.get("Archives")) count("archive",text(row,"State"));
                for(var row:n.get("Failed")) count("archive","failed");
                for(var entry:n.get("Checks").properties()) count("check/"+entry.getKey(),entry.getValue().asText());
            }
            case "p17" -> measures.addAll(ScoredMetrics.pairs(n));
            case "p9_scores","p10_scores" -> measures.addAll(ScoredMetrics.sites(n,type.equals("p9_scores")));
        }
    }

    public static Artifact read(Path file) throws IOException {
        var report=new RunReport();
        MessageDigest hash;
        try {hash=MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
        try(var stream=new DigestInputStream(Files.newInputStream(file),hash);
            var parser=JSON.createParser(stream)) {
            while(parser.nextToken()!=null) {
                require(parser.isExpectedStartObjectToken(),"Expected a report object");
                report.accept(JSON.readTree(parser));
            }
        }
        require(report.type!=null,"Empty report; use verify --summary for zero sites");
        if (report.type.equals("lock")) {
            require(report.sites.values().stream().allMatch(m->m.size()==2),"Incomplete lock site pair");
            require(report.expectedRows==-1 || report.expectedRows==report.sites.size()*2L,"Truncated lock report");
        }
        return new Artifact(file.getFileName().toString(),HexFormat.of().formatHex(hash.digest()),report.type,
                report.counts,report.measures,report.version,report.execution,report.coverage);
    }

    public static void write(List<Path> files, OutputStream out) throws IOException {
        var artifacts=new ArrayList<Artifact>();
        var seen=new HashSet<String>();
        for (var file:files) {
            Artifact artifact;
            try { artifact=read(file); }
            catch(IOException e) { throw new IOException(file.getFileName()+": "+e.getMessage(),e); }
            require(seen.add(artifact.sha256()),"Duplicate artifact: "+file.getFileName());
            artifacts.add(artifact);
        }
        out.write(JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(new Summary(2,artifacts)));
        out.flush();
    }
}
