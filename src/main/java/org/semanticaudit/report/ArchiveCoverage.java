package org.semanticaudit.report;

import com.fasterxml.jackson.databind.*;
import java.io.IOException;
import java.util.*;
import static org.semanticaudit.report.RunReport.*;

/** P18 counts independent input archives, never classes as analyzed applications. */
final class ArchiveCoverage {
    private static final List<String> FIELDS = List.of("Classes","Methods","Bodies","Graphs","WithLines","Direct",
            "Local","Dependency","Inherited","OwnerAbsent","Unresolved","Dynamic");

    static JsonNode validate(JsonNode n) throws IOException {
        int version=number(n,"Version"), requested=number(n,"Requested"), reported=number(n,"Reported");
        var rows=array(n,"Archives");
        var failed=array(n,"Failed");
        var checks=object(n,"Checks");
        require(requested>0 && reported==rows.size() && requested==(long)reported+failed.size(),"Invalid archive population");
        String execution = reported==0 ? "failed" : reported==requested ? "performed" : "partial";
        require(execution.equals(text(checks,"archiveStructure")),"Inconsistent archive execution");
        for (String name : List.of("dependencyBodies","runtimeDispatch","businessSemantics","vulnerabilityAssessment","sourceComparison"))
            require("not_run".equals(text(checks,name)), "Unexpected check in P18: "+name);
        var ids = new HashSet<String>();
        var sums = new TreeMap<String,Long>();
        var states = new TreeMap<String,Integer>();
        var layers = new HashMap<String,Map<String,JsonNode>>();
        for (var layer : array(n,"Layers")) {
            var index=layers.computeIfAbsent(text(layer,"Id"),k->new HashMap<>());
            require(index.put(text(layer,"Layer"),layer)==null,"Repeated archive layer");
        }
        for (var row : rows) {
            String id=text(row,"Id"), state=text(row,"State");
            require(ids.add(id) && Set.of("counted","partial","no_parsed_classes").contains(state),"Invalid archive ID or state");
            states.merge(state,1,Integer::sum);
            int bodies=number(row,"Bodies");
            require((number(row,"Classes")==0)==state.equals("no_parsed_classes")
                    && number(row,"Graphs")<=bodies && number(row,"WithLines")<=bodies && bodies<=number(row,"Methods")
                    && number(row,"Direct")== (long)number(row,"Local")+number(row,"Dependency")+number(row,"Inherited")
                    +number(row,"OwnerAbsent")+number(row,"Unresolved"),"Archive count mismatch");
            var layout=layers.remove(id);
            require(layout!=null && layout.keySet().equals(Set.of("application","container","nested","dependency")),
                    "Missing archive layer");
            JsonNode dep=layout.remove("dependency");
            require(dep.path("Bodies").isNull() && dep.path("Calls").isNull(),"Dependency bodies must remain unmeasured");
            for (String field : List.of("Classes","Methods","Bodies","Calls")) {
                long sum=0;
                for (var layer : layout.values()) sum+=number(layer,field);
                require(sum==number(row,field.equals("Calls")?"Direct":field),"Layer total mismatch");
            }
            for (var field : FIELDS) sums.merge(field,(long)number(row,field),Long::sum);
        }
        require(layers.isEmpty(),"Unmatched layer");
        for (var reason : array(n,"Reasons"))
            require(ids.contains(text(reason,"Id")) && number(reason,"Count")>0,"Invalid archive diagnostic");
        for (var field : FIELDS)
            require(sums.getOrDefault(field,0L)==number(object(n,"Totals"),field),"Bad archive total: "+field);
        var result=new ObjectMapper().createObjectNode();
        result.put("unit","archive").put("requested",requested).put("execution",execution);
        result.set("checks",checks);
        result.set("totals",n.get("Totals"));
        var coverage=result.putObject("coverage");
        coverage.put("Counted",states.getOrDefault("counted",0)).put("Partial",states.getOrDefault("partial",0))
                .put("NoParsedClasses",states.getOrDefault("no_parsed_classes",0)).put("Failed",failed.size());
        if(version==2) {
            require(coverage.equals(object(n,"Coverage")),"Archive coverage mismatch");
            var deps=array(n,"Dependencies");
            var indexes=new HashMap<String,JsonNode>();
            for (int i=0;i<deps.size();i++) indexes.put(String.format(Locale.ROOT,"D%03d",i+1),deps.get(i));
            var excluded=new HashMap<String,Set<String>>();
            var seen=new HashSet<List<String>>();
            for(var issue:array(n,"DependencyIssues")) {
                String id=text(issue,"Id"), stage=text(issue,"Stage");
                require("dependency".equals(text(issue,"Role")) && indexes.containsKey(id)
                        && indexes.get(id).equals(issue.path("Hash")) && seen.add(List.of(id,stage,text(issue,"Reason")))
                        && (!array(issue,"Affected").isEmpty() || reported==0 && Set.of("open","budget").contains(stage)),
                        "Invalid dependency issue");
                var affectedIds=new HashSet<String>();
                for(var affected : issue.get("Affected")) {
                    require(ids.contains(affected.asText()) && affectedIds.add(affected.asText()),"Unknown or repeated affected archive");
                    if(!stage.equals("declarations")) excluded.computeIfAbsent(affected.asText(),k->new HashSet<>()).add(id);
                }
            }
            for(var row:rows) {
                var expected=new HashSet<>(indexes.keySet());
                expected.removeAll(excluded.getOrDefault(text(row,"Id"),Set.of()));
                for(var used:array(row,"UsedDependencies")) require(expected.remove(used.asText()),"Bad dependency reference");
                require(expected.isEmpty(),"Unaccounted dependency");
            }
            result.set("dependencyIssues",n.get("DependencyIssues"));
        }
        for(var f:failed) {
            require(ids.add(text(f,"Id")),"Duplicate archive");
            text(f,"Reason");
            if(version==2) {
                require("archive".equals(text(f,"Role")),"Invalid primary failure");
                text(f,"Stage");
            }
        }
        result.set("failed",failed);
        return result;
    }
}
