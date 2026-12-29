package org.semanticaudit.source;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.semanticaudit.ir.Facts.Unit;

public interface Frontend {
    List<Unit> parse(Path root) throws IOException;
}
