package org.semanticaudit;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.bytecode.JarInventory;
import org.semanticaudit.bytecode.JarInventory.Limits;
import org.semanticaudit.cli.Main;
import org.semanticaudit.ir.Structure;
import org.springframework.asm.*;
import static org.springframework.asm.Opcodes.*;
import static org.junit.jupiter.api.Assertions.*;

class JarInventoryTest {
    @TempDir Path dir;

    private byte[] sample(String owner, String target) {
        var c = new ClassWriter(0);
        c.visit(V17,ACC_PUBLIC,owner,null,"java/lang/Object",null);
        var m = c.visitMethod(ACC_PUBLIC|ACC_STATIC,"step","()V",null,null);
        m.visitCode();
        if (target != null) m.visitMethodInsn(INVOKESTATIC,target,"step","()V",false);
        m.visitInsn(RETURN);
        m.visitMaxs(0,0);
        m.visitEnd();
        var init = c.visitMethod(ACC_STATIC,"<clinit>","()V",null,null);
        init.visitCode();
        init.visitLdcInsn("semanticaudit.fixture.initialized");
        init.visitLdcInsn("unexpected");
        init.visitMethodInsn(INVOKESTATIC,"java/lang/System","setProperty",
                "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",false);
        init.visitInsn(POP);
        init.visitInsn(RETURN);
        init.visitMaxs(2,0);
        init.visitEnd();
        c.visitEnd();
        return c.toByteArray();
    }

    private byte[] zip(Map<String,byte[]> files) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new ZipOutputStream(bytes)) {
            for (var entry : new TreeMap<>(files).entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    @Test void nestedLayoutsAndClassInitialization() throws Exception {
        String before = System.getProperty("semanticaudit.fixture.initialized");
        for (String prefix : List.of("BOOT-INF","WEB-INF")) {
            var nested = zip(Map.of("dep/B.class",sample("dep/B",null),"other.jar",new byte[3]));
            var path = Files.write(dir.resolve("example.jar"),zip(Map.of(
                    prefix+"/classes/app/A.class",sample("app/A","dep/B"),
                    prefix+"/lib/library.jar",nested,"../sentinel",new byte[1])));
            var r = JarInventory.scan(path,null,Limits.DEFAULT);
            assertEquals(prefix.equals("BOOT-INF") ? "boot" : "war",r.layout());
            assertEquals(1,r.nestedJars());
            assertEquals(2,r.classes());
            assertEquals(4,r.graphs());
            assertEquals(1,r.exactDeclarations());
            assertEquals(1,r.diagnostics().get("deeper_archive_skipped"));
            assertEquals(before,System.getProperty("semanticaudit.fixture.initialized"));
            assertFalse(Files.exists(dir.resolve("sentinel")));
        }
    }

    @Test void dependencyIndexDoesNotInflateTotalsOrChangeInput() throws Exception {
        byte[] original = zip(Map.of("A.class",sample("A","B")));
        var a = Files.write(dir.resolve("a.jar"),original);
        var b = Files.write(dir.resolve("b.jar"),zip(Map.of("B.class",sample("B",null))));
        var alone = JarInventory.scan(a,null,Limits.DEFAULT);
        var linked = JarInventory.scan(a,List.of(b),null,Limits.DEFAULT);
        assertEquals(0,alone.links().dependencyMatches());
        assertEquals(1,linked.links().dependencyMatches());
        assertEquals(alone.methods(),linked.methods());
        assertEquals(1,linked.links().ownerNotSupplied());
        assertArrayEquals(original,Files.readAllBytes(a));
    }

    @Test void diagnosticReasonsAndBudgetFailures() throws Exception {
        var ok = sample("A",null);
        var newer = ok.clone();
        newer[7] = 100;
        var jar = Files.write(dir.resolve("partial.jar"),zip(Map.of("A.class",ok,"copy.class",ok,
                "bad.class",new byte[5],"future.class",newer,"META-INF/versions/17/A.class",ok)));
        var r = JarInventory.scan(jar,null,Limits.DEFAULT);
        assertEquals(1,r.classes());
        assertEquals(Set.of("duplicate_type_first_kept","invalid_class","unsupported_major","versioned_entry_skipped"),
                r.diagnostics().keySet());
        for (var limit : List.of(new Limits(1,99999,10,9999,10),new Limits(99999,1,10,9999,10),
                new Limits(99999,99999,1,9999,10),new Limits(99999,99999,10,1,10),
                new Limits(99999,99999,10,9999,1)))
            assertThrows(IOException.class,() -> JarInventory.scan(jar,null,limit));
        var output = new ByteArrayOutputStream();
        Files.writeString(jar,"broken");
        assertThrows(IOException.class,() -> Main.run(new String[]{"jar-stats",jar.toString()},output,System.err));
        assertEquals(0,output.size());
    }

    @Test void symbolsKeepDescriptorsAndCallMultiplicity() {
        var source = new Structure();
        var binary = new Structure();
        String id = Structure.id("p/Outer$Nested","read","([I)I");
        assertEquals("p.Outer$Nested#read([I)I",id);
        source.addMethod(id);
        binary.addMethod(Structure.id("p/Outer$Nested","read","([J)J"));
        source.call("run",id);
        source.call("run",id);
        binary.call("run",id);
        assertEquals(0,binary.compare(source).matchedMethods());
        assertEquals(1,binary.compare(source).matchedCalls());
    }

    private byte[] version(int major) {
        var bytes = sample("A",null);
        bytes[7] = (byte)major;
        return bytes;
    }

    @Test void releaseSelectionIsPerArchiveAndIndependentOfEntryOrder() throws Exception {
        var manifest = "Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] lib = zip(Map.of("A.class",version(52),"META-INF/versions/11/A.class",version(55),
                "META-INF/versions/21/A.class",version(65),"META-INF/MANIFEST.MF",manifest));
        for (byte[] bytes : List.of(lib,zip(Map.of("BOOT-INF/lib/one.jar",lib)))) {
            var path = Files.write(dir.resolve("multi.jar"),bytes);
            for (int release : List.of(8,10,11,17,21)) {
                var r = JarInventory.scan(path,List.of(),null,Limits.DEFAULT,release);
                assertEquals(2,r.version());
                assertEquals(1,r.classes());
                assertEquals(release<11 ? 0 : 1,r.selectedVersions());
                assertEquals(Map.of(release<11 ? "52" : release<21 ? "55" : "65",1),r.majorVersions());
            }
            assertThrows(IOException.class,() -> JarInventory.scan(path,List.of(),null,Limits.DEFAULT,7));
        }
    }

    @Test void layerPriorityAndDependencySeparation() throws Exception {
        var dep = Files.write(dir.resolve("dep.jar"),zip(Map.of("D.class",sample("D",null))));
        var path = Files.write(dir.resolve("war.jar"),zip(Map.of(
                "A.class",version(52),"WEB-INF/classes/A.class",version(65),
                "WEB-INF/lib/one.jar",zip(Map.of("A.class",version(55),"B.class",sample("B","D"))),
                "Loader.class",sample("Loader",null))));
        var r = JarInventory.scan(path,List.of(dep),null,Limits.DEFAULT);
        assertEquals(3,r.classes());
        assertEquals(2,r.diagnostics().get("duplicate_type_first_kept"));
        for (var layer : List.of("application","container","nested","dependency"))
            assertEquals(1,r.layers().get(layer).classes());
        assertEquals(0,r.layers().get("dependency").bodies());
        assertEquals(1,r.links().dependencyMatches());
    }

    @Test void inheritanceSearchIsBoundedAndDoesNotGuessAtInterfaces() {
        var app = new Structure();
        var dep = new Structure();
        for (String type : List.of("Base","Left","Right")) {
            dep.addType(type);
            dep.parents(type,"java.lang.Object",List.of());
            dep.addMethod(type+"#step()V");
            dep.inheritedCandidate(type+"#step()V");
        }
        app.parents("A","Base",List.of("Left"));
        app.parents("B","java.lang.Object",List.of("Left"));
        app.parents("C","java.lang.Object",List.of("Left","Right"));
        app.parents("D","Absent",List.of("Left"));
        app.parents("E","E",List.of());
        for (String type : List.of("A","B","C","D","E")) {
            app.addType(type);
            app.call("test",type+"#step()V");
        }
        app.call("test","A#<init>()V");
        var stats = app.inherited(dep);
        assertEquals(1,stats.superclass());
        assertEquals(1,stats.superinterface());
        assertEquals(Map.of("ambiguous_interfaces",1,"missing_ancestor",1,"hierarchy_cycle",1,"initializer",1),
                stats.unresolved());
    }

    @Test void lambdaProjectionCannotDoubleCountOrGuessAnOwner() {
        var source = new Structure();
        var code = new Structure();
        code.call("lambda","t");
        code.lambda("lambda","outer");
        source.call("outer","t");
        assertEquals(1,code.compare(source).lambdaAdditionalCalls());
        source.call("lambda","t");
        assertEquals(1,code.compare(source).matchedCalls());
        assertEquals(0,code.compare(source).lambdaAdditionalCalls());
        code.call("lambda","t");
        code.lambda("lambda","another");
        assertEquals(0,code.compare(source).lambdaAdditionalCalls());
    }
}
