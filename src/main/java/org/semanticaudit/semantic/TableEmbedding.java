package org.semanticaudit.semantic;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.JsonParser;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.semanticaudit.ir.Facts;

// Fixed local word vectors. No fitting, code execution, remote requests or caller context.
public final class TableEmbedding implements LocalEmbedding {
    private final String id;
    private final Map<String,double[]> words = new HashMap<>();
    private final FieldEmbedding fallback = new FieldEmbedding();

    public TableEmbedding(Path path) throws IOException {
        byte[] bytes = Files.readAllBytes(path);
        var json = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        JsonNode table = json.readTree(bytes);
        if (table == null || !table.isObject() || table.isEmpty()) throw new IOException("Empty vector table");
        int dim = -1;
        for (var pair : table.properties()) {
            var values = pair.getValue();
            if (dim < 0) dim = values.size();
            if (!values.isArray() || dim == 0 || values.size() != dim || pair.getKey().isBlank())
                throw new IOException("Invalid token or vector dimension");
            double[] row = new double[dim];
            double norm = 0;
            for (int i = 0; i < dim; i++) {
                if (!values.get(i).isNumber()) throw new IOException("Expected numeric vector");
                row[i] = values.get(i).doubleValue();
                norm = Math.hypot(norm, row[i]);
            }
            if (!Double.isFinite(norm) || norm == 0) throw new IOException("Invalid vector norm");
            for (int i = 0; i < dim; i++) row[i] /= norm;
            words.put(pair.getKey(), row);
        }
        id = "local-table-v1/" + fallback.modelId() + "/" + Facts.digest(bytes);
    }

    @Override public String modelId() { return id; }

    @Override public Map<String,Double> encode(Input input) {
        var vector = new TreeMap<String,Double>();
        fallback.encode(input).forEach((key, weight) -> {
            int separator = key.indexOf(':');
            String channel = key.substring(0, separator);
            double[] row = words.get(key.substring(separator + 1));
            if (row == null || channel.equals("type") || channel.equals("source")) vector.put(key, weight);
            else for (int i = 0; i < row.length; i++)
                vector.merge("dense:" + channel + ":" + i, row[i] * weight, Double::sum);
        });
        return vector;
    }
}
