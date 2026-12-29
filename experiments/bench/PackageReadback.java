import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Separate JDBC client. Only the distribution contributes a driver. */
public final class PackageReadback {
    public static void main(String[] args) throws Exception {
        if (args.length != 3 || !Files.isRegularFile(Path.of("snapshots.db")))
            throw new IllegalArgumentException("Expected database, train ID, test ID and JAR");
        var expected = Map.of("train", args[0], "test", args[1]);
        var files = Map.of("train", "Inventory.java", "test", "Counter.java");
        var url = "jdbc:sqlite:file:snapshots.db?mode=ro";
        var driver = DriverManager.getDriver(url);
        var archive = Path.of(driver.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
        if (!Files.isSameFile(Path.of(args[2]), archive))
            throw new IllegalStateException("JDBC driver was loaded from outside the distribution");
        try (var db = DriverManager.getConnection(url); var sql = db.createStatement()) {
            try (var result = sql.executeQuery("PRAGMA quick_check")) {
                if (!result.next() || !"ok".equals(result.getString(1)) || result.next())
                    throw new IllegalStateException("SQLite integrity check failed");
            }
            try (var result = sql.executeQuery("PRAGMA user_version")) {
                if (!result.next() || result.getInt(1) != 1)
                    throw new IllegalStateException("Unexpected SQLite schema");
            }
            var seen = new HashSet<String>();
            try (var rows = sql.executeQuery("""
                    SELECT s.split, s.id, f.path, f.facts
                    FROM snapshot s LEFT JOIN file f ON s.id=f.snapshot_id ORDER BY s.split
                    """)) {
                while (rows.next()) {
                    String split = rows.getString(1);
                    if (!expected.containsKey(split) || !seen.add(split)
                            || !expected.get(split).equals(rows.getString(2)) || !files.get(split).equals(rows.getString(3)))
                        throw new IllegalStateException("Unexpected or duplicated snapshot");
                    String json = Files.readString(Path.of(split + ".jsonl")).strip();
                    if (!json.endsWith("\"unit\":" + rows.getString(4) + "}"))
                        throw new IllegalStateException("Stored unit differs from exported snapshot");
                }
            }
            if (!seen.equals(expected.keySet())) throw new IllegalStateException("Missing snapshot");
            try (var rows = sql.executeQuery("SELECT COUNT(*) FROM call WHERE target IS NOT NULL")) {
                if (!rows.next() || rows.getInt(1) <= 0)
                    throw new IllegalStateException("Call view empty");
            }
            System.out.println("PASS SQLite read-only schema=1 snapshots=2 units=2");
        }
    }
}
