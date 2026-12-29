package org.semanticaudit;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.file.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.semanticaudit.report.RunReport;
import static org.junit.jupiter.api.Assertions.*;

class RunReportTest {
    @TempDir Path dir;
    private RunReport.Artifact read(String value) throws IOException {
        return RunReport.read(Files.writeString(dir.resolve("in.json"),value));
    }

    @Test void rejectTruncationMixedVersionsAndDuplicates() throws Exception {
        String row="""
                {"mode":"D","version":1,"evidence":null,"status":"unknown","expectedRows":4,
                 "modelHash":"%s","snapshot":"%s","kind":"lock_release_obligation","budget":10,
                 "caller":"X","file":"X.java","line":1,"column":2}
                """.formatted("0".repeat(64),"1".repeat(64));
        String pair=row+row.replace("\"D\"","\"Proposed\"");
        String complete=pair+pair.replace("\"line\":1","\"line\":2");
        assertEquals(2,read(complete).counts().get("D").get("unknown"));
        for(String invalid:new String[]{pair,pair+row,pair+pair,complete+"{",complete+"{}",
                row+complete.replace("\"version\":1","\"version\":2"),complete.replace("\"budget\":10","\"budget\":0"),
                complete.replaceFirst("\"budget\":10","\"budget\":1"),complete.replace("\"version\":1","\"version\":1,\"version\":1"),
                "[]","{\"version\":3,\"methods\":[],\"modelHash\":\"x\"}"})
            assertThrows(IOException.class,()->read(invalid));
    }

    @Test void zeroSitesNeedExplicitRunState() throws Exception {
        String zero="""
                {"version":1,"kind":"verification_run","ir":8,"execution":"completed","coverage":"all_unresolved",
                 "modelHash":"%s","snapshot":"%s","sites":0,"emitted":0,"results":0,"statuses":{},
                 "files":1,"diagnosticFiles":1,"calls":2,"unresolvedCalls":2}
                """.formatted("0".repeat(64),"1".repeat(64));
        assertEquals("all_unresolved",read(zero).coverage());
        assertThrows(IOException.class,()->read(zero.replace("\"sites\":0","\"sites\":1")));
        assertThrows(IOException.class,()->read(zero.replace("all_unresolved","complete")));
        assertThrows(IOException.class,()->read(zero.replace("all_unresolved","no_applicable_sites")));
        assertThrows(IOException.class,()->read(""));
        assertEquals("failed",read("""
                {"version":1,"kind":"verification_run","ir":8,"execution":"failed",
                 "coverage":"not_run","failureStage":"input","emitted":0}
                """).execution());
    }

    @Test void separateLegacyHistoryScaleAndWeb() throws Exception {
        String item="{\"ir\":7,\"artifact\":\"a\",\"counts\":{}}";
        assertEquals("history",read(item).kind());
        assertThrows(IOException.class,()->read(item+item.replace("7","8")));
        assertEquals("scale",read("{\"Jar\":\"v\",\"Results\":[]}").kind());
        assertEquals(1,read("""
                {"version":1,"cases":{"x":{"status":"query_predicted"}},"incompleteProfile":{"status":"unknown"}}
                """).counts().get("incomplete").get("unknown"));
    }
}
