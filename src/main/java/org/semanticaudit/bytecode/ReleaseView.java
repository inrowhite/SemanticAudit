package org.semanticaudit.bytecode;

import java.io.*;
import java.util.*;
import java.util.jar.Manifest;

// Each archive owns its manifest. A later manifest must not change already emitted classes.
final class ReleaseView {
    private static final String PREFIX = "META-INF/versions/";
    private record Choice(String path,int version) {}
    private final Map<String,Choice> choices = new LinkedHashMap<>();
    private final int release;
    private boolean multi;
    private int versioned;
    private final Set<String> names = new HashSet<>();

    ReleaseView(int release) { this.release = release; }
    void manifest(byte[] bytes) throws IOException {
        var attrs = new Manifest(new ByteArrayInputStream(bytes)).getMainAttributes();
        multi = Boolean.parseBoolean(attrs.getValue("Multi-Release"));
    }
    void add(String name) throws IOException {
        if (!names.add(name)) throw new IOException("duplicate_class_entry");
    }
    Set<String> select() {
        for (String name : names) {
            String key = name;
            int v = 0;
            int start = name.startsWith("BOOT-INF/classes/") ? "BOOT-INF/classes/".length()
                    : name.startsWith("WEB-INF/classes/") ? "WEB-INF/classes/".length() : 0;
            if (name.startsWith(PREFIX,start)) {
                versioned++;
                if (!multi) continue;
                int from = start + PREFIX.length(), slash = name.indexOf('/',from);
                if (slash <= from || slash-from > 3 || name.charAt(from)=='0') continue;
                String number = name.substring(from,slash);
                if (!number.chars().allMatch(c -> c>='0' && c<='9')) continue;
                v = Integer.parseInt(number);
                if (v < 9 || v > release) continue;
                key = name.substring(0,start)+name.substring(slash+1);
            }
            var old = choices.get(key);
            if (old == null || old.version < v) choices.put(key,new Choice(name,v));
        }
        var selected = new HashSet<String>();
        choices.values().forEach(c -> selected.add(c.path()));
        return selected;
    }
    int selectedVersions() { return (int) choices.values().stream().filter(c -> c.version > 0).count(); }
    int skippedVersions() { return versioned-selectedVersions(); }
    int replaced() { return names.size()-choices.size()-skippedVersions(); }
}
