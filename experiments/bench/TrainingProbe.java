import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.semanticaudit.cli.Main;
import org.semanticaudit.cluster.CompleteLinkage;
import org.semanticaudit.cluster.RoleModel;
import org.semanticaudit.ir.Facts;
import org.semanticaudit.semantic.Features.Mode;

/** Standalone harness. Input generation, reference labels and scoring are outside timed sections. */
public class TrainingProbe {
    private static final PrintStream LOG = System.err;
    private static long lookups;
    private static final class Counted extends TreeMap<String,Double> {
        @Override public Double getOrDefault(Object key, Double fallback) {
            lookups++;
            return super.getOrDefault(key,fallback);
        }
    }

    private static byte[] invoke(String... args) throws Exception {
        var out = new ByteArrayOutputStream();
        Main.run(args, out, LOG);
        return out.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        String task = args[0];
        int n = Integer.parseInt(args[1]);
        Path data = Path.of(args[2]), run = Path.of(args[3]);
        var vectors = new TreeMap<String,SortedMap<String,Double>>();
        var directions = new TreeMap<String,Integer>();
        for (int i=0; i<n; i++) {
            String key = "op" + i;
            var v = new Counted();
            switch (task) {
                case "same" -> v.put("only",1.0);
                case "sparse" -> { v.put("bucket"+(i%16),0.96); v.put("rare"+i,0.28); }
                case "distinct" -> v.put("only"+i,1.0);
                case "opposite" -> { v.put("only",1.0); directions.put(key, i%2==0 ? 1 : -1); }
                case "boundary" -> {
                    double x = switch(i%4) {
                        case 0 -> 1.0;
                        case 1 -> Math.nextDown(0.70);
                        case 2 -> 0.70;
                        default -> Math.nextUp(0.70);
                    };
                    v.put("common",x);
                    if (x<1) v.put("own"+i,Math.sqrt(1-x*x));
                }
                default -> throw new IllegalArgumentException(task);
            }
            vectors.put(key,v);
        }
        String train = run.resolve("train.jsonl").toString();
        String test = run.resolve("test.jsonl").toString();
        String model = run.resolve("model.json").toString();
        String database = run.resolve("facts.db").toString();
        var input = new BufferedReader(new InputStreamReader(System.in));
        for (String state : List.of("cold","warm")) {
            CompleteLinkage.startCounting();
            lookups = 0;
            byte[] frozen = null, prediction = null;
            RoleModel clusters = null;
            long start = System.nanoTime();
            if (task.equals("fit")) {
                frozen = invoke("transfer-fit",data.resolve("train.jsonl").toString());
            } else if (task.equals("pipeline")) {
                Files.write(Path.of(train),invoke("train",data.resolve("train").toString(),database));
                Files.write(Path.of(model),frozen = invoke("transfer-fit",train));
                Files.write(Path.of(test),invoke("test",data.resolve("test").toString(),database));
                Files.write(run.resolve("prediction.json"),prediction = invoke("transfer-evaluate",model,test));
            } else {
                clusters = RoleModel.fitVectors(Mode.LOCAL,0.70,new TreeMap<>(),vectors,directions);
            }
            long ns = System.nanoTime()-start;
            var stats = CompleteLinkage.stopCounting();
            var row = new LinkedHashMap<String,Object>();
            row.put("state",state);
            row.put("nanos",ns);
            row.put("lookups",lookups);
            row.put("stats",stats);
            var json = new ObjectMapper();
            if (clusters!=null) {
                row.put("groups",clusters.clusters().size());
                row.put("clusters",Facts.digest(json.writeValueAsBytes(clusters.clusters())));
            }
            if (frozen!=null) row.put("model",Facts.digest(frozen));
            if (prediction!=null) row.put("prediction",Facts.digest(prediction));
            System.out.println(json.writeValueAsString(row));
            System.out.flush();
            if(!"ok".equals(input.readLine())) throw new IOException("Missing benchmark acknowledgement");
        }
    }
}
