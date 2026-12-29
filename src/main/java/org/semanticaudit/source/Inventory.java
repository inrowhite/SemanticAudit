package org.semanticaudit.source;

import java.util.*;
import org.semanticaudit.ir.Facts.Unit;
import org.semanticaudit.ir.Facts.Kind;

public final class Inventory {
    public record Counts(int files, int methods, int calls, int resolved, int errors,
                         int withBody, int methodsWithGaps, SortedMap<String,Integer> gapMethods,
                         SortedMap<String,Integer> diagnostics) {}
    private int files, methods, calls, resolved, errors, withBody, gaps;
    private final SortedMap<String,Integer> diagnostics = new TreeMap<>();
    private final SortedMap<String,Integer> reasons = new TreeMap<>();

    public void accept(Unit u) {
        files++;
        methods += u.methods().size();
        calls += u.calls().size();
        resolved += (int) u.calls().stream().filter(c -> c.target() != null).count();
        errors += u.problems().size();
        u.problems().forEach(p -> diagnostics.merge(p.code(), 1, Integer::sum));
        for (var method : u.methods()) {
            if (method.flow() == null) continue;
            withBody++;
            var unique = new HashSet<String>();
            for (var n : method.flow().nodes()) if (n.kind() == Kind.GAP) unique.add(n.value());
            if (!unique.isEmpty()) gaps++;
            for (var reason : unique) reasons.merge(reason, 1, Integer::sum);
        }
    }

    public void merge(Counts c) {
        files += c.files();
        methods += c.methods();
        calls += c.calls();
        resolved += c.resolved();
        errors += c.errors();
        withBody += c.withBody();
        gaps += c.methodsWithGaps();
        c.gapMethods().forEach((k,v) -> reasons.merge(k,v,Integer::sum));
        c.diagnostics().forEach((k,v) -> diagnostics.merge(k,v,Integer::sum));
    }

    public Counts counts() {
        return new Counts(files, methods, calls, resolved, errors, withBody, gaps,
                new TreeMap<>(reasons), new TreeMap<>(diagnostics));
    }
}
