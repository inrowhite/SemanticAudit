package org.semanticaudit.cli;

import com.fasterxml.jackson.databind.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

final class ModulePlan {
    record Group(SortedMap<String,SortedSet<String>> graph, List<Path> files) {}

    static List<Group> groups(Map<String,List<Path>> modules, Path manifest) throws IOException {
        var edges = new TreeMap<String,SortedSet<String>>();
        var neighbors = new TreeMap<String,Set<String>>();
        for (var name : modules.keySet()) {
            edges.put(name, new TreeSet<>());
            neighbors.put(name, new TreeSet<>());
        }
        if (manifest != null) {
            var json = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            var root = json.readTree(manifest.toFile());
            if (!root.isObject() || root.size() != modules.size()) throw new IOException("Expected all modules");
            for (var name : modules.keySet()) {
                var list = root.path(name);
                if (!list.isArray()) throw new IOException("Missing dependency array for " + name);
                for (var item : list) {
                    String ref = item.textValue();
                    if (ref == null || !modules.containsKey(ref) || name.equals(ref) || !edges.get(name).add(ref))
                        throw new IOException("Invalid dependency of " + name + ": " + item);
                    neighbors.get(name).add(ref);
                    neighbors.get(ref).add(name);
                }
            }
        }
        var result = new ArrayList<Group>();
        var seen = new HashSet<String>();
        for (String name : edges.keySet()) {
            if (!seen.add(name)) continue;
            var queue = new ArrayDeque<String>();
            queue.add(name);
            var graph = new TreeMap<String,SortedSet<String>>();
            var files = new ArrayList<Path>();
            while (!queue.isEmpty()) {
                String current = queue.remove();
                graph.put(current, edges.get(current));
                files.addAll(modules.get(current));
                for (String ref : neighbors.get(current)) if (seen.add(ref)) queue.add(ref);
            }
            result.add(new Group(graph, files));
        }
        return result;
    }
}
