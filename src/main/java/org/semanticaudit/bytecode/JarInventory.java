package org.semanticaudit.bytecode;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import org.semanticaudit.ir.Structure;
import org.semanticaudit.semantic.CounterBehavior;
import org.springframework.asm.*;
import static org.springframework.asm.Opcodes.*;

public final class JarInventory {
    public record Limits(long archiveBytes, long expandedBytes, int entries, int classBytes, int methods) {
        public static final Limits DEFAULT = new Limits(512L<<20, 512L<<20, 100000, 4<<20, 250000);
    }
    public record Layer(int classes,int methods,int bodies,int calls) {}
    public record Report(int version, String sha256, String layout, int nestedJars, int entries, int classEntries,
                         int nestedClasses, int nestedMethods, int dependencyEntries,
                         int classes, int methods, int synthetic, int bridges, int initializers, int annotations,
                         int bodies, int withLines, int graphs, long instructions, long normalEdges, int handlerRanges,
                         int directCalls, int exactDeclarations, int unmatchedDeclarations, int dynamicCalls,
                         SortedMap<String,Integer> majorVersions, SortedMap<String,Integer> diagnostics,
                         List<String> dependencyHashes, Structure.Links links, Structure.Match comparison,
                         Structure.Inheritance inheritance, int release, int selectedVersions,
                         SortedMap<String,Layer> layers,
                         List<SortedMap<String,Integer>> dependencyDiagnostics) {}
    // Codes and input ordinals only. Paths and JVM/ZIP exception text stay out of shared reports.
    public static final class InputFailure extends IOException {
        private final String role, stage, reason;
        private final int ordinal;

        private InputFailure(int ordinal, String stage, String reason, Throwable cause) {
            super(reason, cause);
            this.ordinal = ordinal;
            this.role = ordinal == 0 ? "archive" : "dependency";
            this.stage = stage;
            this.reason = reason;
        }

        public String diagnosticJson() {
            return String.format(Locale.ROOT, """
                    {"version":1,"kind":"inventory_error","role":"%s","ordinal":%d,"stage":"%s","reason":"%s"}""",
                    role, ordinal, stage, reason);
        }
    }
    private CounterProbe.Index counters;

    public static CounterBehavior.Report compareCounters(Path file, String snapshot,
            Map<String,CounterBehavior.View> source) throws IOException {
        var scan = new JarInventory(Limits.DEFAULT,21);
        scan.counters = new CounterProbe.Index();
        String hash = scan.archive(file);
        if (scan.boot || scan.war || scan.diagnostics.keySet().stream().anyMatch(k ->
                !Set.of("module_info_skipped","base_entry_replaced","versioned_entry_skipped").contains(k)))
            throw new IOException("Expected a complete plain counter fixture: "+scan.diagnostics);
        scan.counters.compose();
        return CounterBehavior.compare(snapshot,hash,scan.release,scan.counters.generated,source,scan.counters.views);
    }

    private final Structure structure = new Structure();
    private final Structure dependencies = new Structure();
    private final List<String> hashes = new ArrayList<>();
    private final List<SortedMap<String,Integer>> dependencyDiagnostics = new ArrayList<>();
    private boolean indexOnly, compareControl;
    private final SortedMap<String,Integer> diagnostics = new TreeMap<>(), versions = new TreeMap<>();
    private final Limits limits;
    private long expanded, instructions, edges;
    private int nested, entries, classEntries, synthetic, bridges, init, annotations, bodies, lines,
            graphs, handlers, calls, dynamic, visitedMethods;
    private boolean boot, war;
    private int nestedClasses, nestedMethods, mainEntries;

    private final int release;
    private int selectedVersions;
    private String layer;
    private final SortedMap<String,Layer> layers = new TreeMap<>();
    private JarInventory(Limits limits,int release) {
        this.limits = limits;
        this.release = release;
        for (String name : List.of("application","container","nested","dependency"))
            layers.put(name,new Layer(0,0,0,0));
    }
    private void addLayer(int methods,int bodies,int calls) {
        var old = layers.get(layer);
        layers.put(layer,new Layer(old.classes+1,old.methods+methods,old.bodies+bodies,old.calls+calls));
    }
    private void note(String why) { diagnostics.merge(indexOnly ? "dependency_" + why : why,1,Integer::sum); }
    private static final class Budget extends RuntimeException {
        Budget(String reason) { super(reason); }
    }

    public static Report scan(Path file, Structure source, Limits limits) throws IOException {
        return scan(file, List.of(), source, limits);
    }

    public static Report scan(Path file, List<Path> libraries, Structure source, Limits limits) throws IOException {
        return scan(file,libraries,source,limits,21);
    }

    public static Report scan(Path file, List<Path> libraries, Structure source, Limits limits, int release) throws IOException {
        if (release < 8 || release > 26) throw new IOException("Expected --release 8..26");
        if (libraries.size() > 64) throw new InputFailure(65,"budget","dependency_limit",null);
        var scan = new JarInventory(limits,release);
        scan.compareControl = source != null;
        String digest = scan.archive(file);
        scan.mainEntries = scan.entries;
        scan.indexOnly = true;
        for (Path path : libraries) {
            var before = new TreeMap<>(scan.diagnostics);
            int types = scan.dependencies.types();
            scan.hashes.add(scan.archive(path));
            if (types == scan.dependencies.types() && Objects.equals(before.get("dependency_duplicate_type_first_kept"),
                    scan.diagnostics.get("dependency_duplicate_type_first_kept"))) scan.note("no_parsed_classes");
            var added = new TreeMap<String,Integer>();
            scan.diagnostics.forEach((key, count) -> {
                int delta = count - before.getOrDefault(key,0);
                if (delta > 0) added.put(key,delta);
            });
            scan.dependencyDiagnostics.add(Collections.unmodifiableSortedMap(added));
        }
        return scan.report(digest,source);
    }

    private String archive(Path file) throws IOException {
        int ordinal = indexOnly ? hashes.size() + 1 : 0;
        String digest;
        try {
            if (!Files.isRegularFile(file)) throw new NoSuchFileException(file.toString());
            if (Files.size(file) > limits.archiveBytes()) throw new Budget("archive_bytes");
            digest = digest(file);
        } catch (Budget e) {
            throw new InputFailure(ordinal,"budget",e.getMessage(),e);
        } catch (IOException e) {
            throw new InputFailure(ordinal,"open","input_unreadable",e);
        }
        try (var zip = new ZipFile(file.toFile())) {
            if (zip.size() > limits.entries()) throw new Budget("entry_limit");
            var view = new ReleaseView(release);
            var classes = new ArrayList<ZipEntry>();
            var libraries = new ArrayList<ZipEntry>();
            var it = zip.entries();
            boolean packaged = false;
            while (it.hasMoreElements()) {
                var entry = it.nextElement();
                String name = entry.getName();
                boot |= !indexOnly && name.startsWith("BOOT-INF/");
                war |= !indexOnly && name.startsWith("WEB-INF/");
                packaged |= name.startsWith("BOOT-INF/") || name.startsWith("WEB-INF/");
                count();
                if (entry.isDirectory()) continue;
                if (name.equalsIgnoreCase("META-INF/MANIFEST.MF")) {
                    try (var in = zip.getInputStream(entry)) { manifest(view,in); }
                } else if (name.endsWith(".class")) {
                    if (!indexOnly) classEntries++;
                    view.add(name);
                    classes.add(entry);
                } else if (name.endsWith(".jar") &&
                        (name.startsWith("BOOT-INF/lib/") || name.startsWith("WEB-INF/lib/")))
                    libraries.add(entry);
            }
            var selected = select(view);
            // Application declarations precede container and library declarations regardless of ZIP order.
            classes.sort(Comparator.comparing(e -> !application(e.getName())));
            for (var entry : classes) if (selected.contains(entry.getName())) {
                layer = indexOnly ? "dependency" : !packaged || application(entry.getName()) ? "application" : "container";
                try (var in = zip.getInputStream(entry)) { readClass(entry.getName(),in,entry); }
            }
            layer = indexOnly ? "dependency" : "nested";
            for (var library : libraries) nested(zip,library);
        } catch (Budget e) {
            throw new InputFailure(ordinal,"budget",e.getMessage(),e);
        } catch (IOException e) {
            throw new InputFailure(ordinal,"read","archive_error",e);
        }
        try {
            if (!digest.equals(digest(file))) throw new IOException("Digest changed");
        } catch (IOException e) {
            throw new InputFailure(ordinal,"verify","input_changed_or_unreadable",e);
        }
        return digest;
    }

    private static String digest(Path file) throws IOException {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            try (var in = new DigestInputStream(Files.newInputStream(file),hash)) {
                in.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    private void count() {
        if (++entries > limits.entries()) throw new Budget("entry_limit");
    }
    private void account(int n) {
        expanded += n;
        if (expanded > limits.expandedBytes()) throw new Budget("expanded_bytes_limit");
    }
    private static boolean application(String name) {
        return name.startsWith("BOOT-INF/classes/") || name.startsWith("WEB-INF/classes/");
    }
    private void manifest(ReleaseView view,InputStream in) throws IOException {
        byte[] bytes = in.readNBytes(1048577);
        account(bytes.length);
        if (bytes.length > 1048576) throw new Budget("manifest_limit");
        view.manifest(bytes);
    }
    private Set<String> select(ReleaseView view) {
        var selected = view.select();
        if (!indexOnly) selectedVersions += view.selectedVersions();
        if (view.skippedVersions()>0) diagnostics.merge((indexOnly ? "dependency_" : "")+
                "versioned_entry_skipped",view.skippedVersions(),Integer::sum);
        if (view.replaced()>0) diagnostics.merge((indexOnly ? "dependency_" : "")+
                "base_entry_replaced",view.replaced(),Integer::sum);
        return selected;
    }

    private void nested(ZipFile zip,ZipEntry library) throws IOException {
        if (!indexOnly) nested++;
        int oldClasses = structure.types(), oldMethods = structure.methods();
        var view = new ReleaseView(release);
        int before = entries;
        try (var stream = nestedStream(zip.getInputStream(library))) {
            for (ZipEntry e; (e=stream.getNextEntry()) != null;) {
                count();
                String name = e.getName();
                if (name.equalsIgnoreCase("META-INF/MANIFEST.MF")) {
                    manifest(view,stream);
                    continue;
                }
                if (name.endsWith(".class")) {
                    if (!indexOnly) classEntries++;
                    view.add(name);
                } else if (name.endsWith(".jar")) note("deeper_archive_skipped");
                drain(stream);
            }
        }
        if (before == entries) note("empty_or_invalid_nested");
        var selected = select(view);
        if (!selected.isEmpty()) try (var stream = nestedStream(zip.getInputStream(library))) {
            for (ZipEntry e; (e=stream.getNextEntry()) != null;) {
                if (selected.contains(e.getName())) readClass(e.getName(),stream,e);
                else drain(stream);
            }
        }
        nestedClasses += structure.types() - oldClasses;
        nestedMethods += structure.methods() - oldMethods;
    }

    private ZipInputStream nestedStream(InputStream in) {
        return new ZipInputStream(new FilterInputStream(in) {
            @Override public int read(byte[] b,int off,int len) throws IOException {
                int n = super.read(b,off,len);
                if (n > 0) account(n);
                return n;
            }
            @Override public int read() throws IOException {
                int n = super.read();
                if (n >= 0) account(1);
                return n;
            }
        });
    }
    private void drain(InputStream in) throws IOException {
        var buf = new byte[8192];
        for (int n; (n=in.read(buf)) != -1;) account(n);
    }
    private void readClass(String name, InputStream in, ZipEntry entry) throws IOException {
        if (name.equals("module-info.class") || name.endsWith("/module-info.class")) {
            note("module_info_skipped");
            drain(in);
            return;
        }
        var buffer = new ByteArrayOutputStream();
        var crc = new CRC32();
        var bytes = new byte[8192];
        for (int n; (n=in.read(bytes)) != -1;) {
            account(n);
            if (buffer.size()+n > limits.classBytes()) throw new Budget("class_bytes_limit");
            crc.update(bytes,0,n);
            buffer.write(bytes,0,n);
        }
        if (entry.getCrc() != -1 && crc.getValue() != entry.getCrc()) throw new IOException("Class CRC mismatch");
        parse(buffer.toByteArray());
    }

    private record MethodInfo(String id, int access, BytecodeFlow flow, CounterProbe probe) {}
    private void parse(byte[] data) {
        if (data.length < 10 || java.nio.ByteBuffer.wrap(data).getInt() != 0xcafebabe) {
            note("invalid_class");
            return;
        }
        int major = (data[6]&255)*256 + (data[7]&255);
        if (!indexOnly) versions.merge(Integer.toString(major),1,Integer::sum);
        if (major > V26) { note("unsupported_major"); return; }
        var methods = new ArrayList<MethodInfo>();
        var ids = new HashSet<String>();
        class Collector extends ClassVisitor {
            String owner,parent;
            boolean isInterface;
            List<String> interfaces;
            final Set<String> candidates = new HashSet<>();
            final Set<String> lambdas = new HashSet<>();
            int marks;
            final Set<String> fields = new HashSet<>();
            @Override public FieldVisitor visitField(int access,String name,String desc,String signature,Object value) {
                if (counters!=null && (access & ACC_STATIC)==0 && (desc.equals("I") || desc.equals("J")))
                    fields.add(owner+"#"+name+":"+desc);
                return null;
            }
            Collector() { super(ASM9); }
            @Override public void visit(int version,int access,String name,String signature,String parent,String[] interfaces) {
                owner = name.replace('/','.');
                this.parent = parent == null ? null : parent.replace('/','.');
                this.interfaces = Arrays.stream(interfaces).map(i -> i.replace('/','.')).toList();
                isInterface = (access & ACC_INTERFACE) != 0;
            }
            @Override public AnnotationVisitor visitAnnotation(String desc,boolean visible) { marks++; return null; }
            @Override public MethodVisitor visitMethod(int access,String name,String desc,String sig,String[] exceptions) {
                if (++visitedMethods > limits.methods()) throw new Budget("method_limit");
                String id = Structure.id(owner,name,desc);
                if (!ids.add(id)) throw new IllegalArgumentException("Duplicate method");
                if ((access & (ACC_PUBLIC|ACC_PROTECTED)) != 0 && !(isInterface && (access & ACC_STATIC) != 0)
                        && !name.startsWith("<")) candidates.add(id);
                if ((access & ACC_SYNTHETIC) != 0 && name.startsWith("lambda$")) lambdas.add(id);
                if (indexOnly) return null;
                var flow = new BytecodeFlow();
                var probe = counters==null ? null : new CounterProbe(flow,owner,fields,access,desc);
                methods.add(new MethodInfo(id,access,flow,probe));
                return probe==null ? flow : probe;
            }
        }
        var collector = new Collector();
        try {
            new ClassReader(data).accept(collector,ClassReader.SKIP_FRAMES);
        } catch (Budget e) {
            throw e;
        } catch (RuntimeException e) {
            note("invalid_class");
            return;
        }
        var index = indexOnly ? dependencies : structure;
        if (!index.addType(collector.owner)) {
            note("duplicate_type_first_kept");
            return;
        }
        index.parents(collector.owner,collector.parent,collector.interfaces);
        collector.candidates.forEach(index::inheritedCandidate);
        if (indexOnly) {
            ids.forEach(index::addMethod);
            addLayer(ids.size(),0,0);
            return;
        }
        int oldBodies = bodies, oldCalls = calls;
        annotations += collector.marks;
        for (var m : methods) {
            structure.addMethod(m.id);
            if ((m.access & ACC_SYNTHETIC) != 0) synthetic++;
            if ((m.access & ACC_BRIDGE) != 0) bridges++;
            if (m.id.contains("#<")) init++;
            if (counters!=null) counters.add(m.id,m.access,m.probe);
            var f = m.flow;
            annotations += f.annotations;
            if (!f.code) {
                if ((m.access & (ACC_NATIVE|ACC_ABSTRACT)) == 0) note("missing_code");
                continue;
            }
            bodies++;
            if (f.lines) lines++;
            if (calls + f.calls.size() > 1000000) throw new Budget("call_limit");
            for (var call : f.calls) structure.call(m.id,call.target());
            calls += f.calls.size();
            for (String target : f.lambdaTargets)
                if (collector.lambdas.contains(target)) structure.lambda(target,m.id);
            dynamic += f.dynamic;
            if (f.legacy) { note("legacy_subroutine"); continue; }
            try {
                var g = f.graph();
                if (compareControl) {
                    boolean branch = false, loop = false;
                    for (var jump : g.jumps().entrySet()) {
                        int from = jump.getKey();
                        branch |= jump.getValue().size() + (g.stops().get(from) ? 0 : 1) > 1;
                        loop |= jump.getValue().stream().anyMatch(to -> to <= from);
                    }
                    structure.control(m.id,branch,loop);
                }
                graphs++;
                instructions += g.instructions();
                edges += g.normalEdges();
                handlers += g.handlers().size();
            } catch (IllegalArgumentException e) { note("incomplete_flow"); }
        }
        addLayer(ids.size(),bodies-oldBodies,calls-oldCalls);
    }
    private Report report(String hash, Structure source) {
        if (classEntries == 0) diagnostics.put("no_classes",1);
        int matched = structure.internalCalls();
        return new Report(Structure.VERSION,hash,boot ? "boot" : war ? "war" : "plain",nested,mainEntries,classEntries,
                nestedClasses,nestedMethods,entries-mainEntries,
                structure.types(),structure.methods(),synthetic,bridges,init,annotations,bodies,lines,graphs,
                instructions,edges,handlers,calls,matched,calls-matched,dynamic,versions,diagnostics,
                List.copyOf(hashes),structure.links(dependencies),source == null ? null : structure.compare(source),
                structure.inherited(dependencies),release,selectedVersions,layers,List.copyOf(dependencyDiagnostics));
    }
}
