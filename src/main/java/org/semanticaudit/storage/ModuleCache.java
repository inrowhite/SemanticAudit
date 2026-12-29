package org.semanticaudit.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.semanticaudit.ir.Facts;

public final class ModuleCache implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int FRONTEND_VERSION = 4;
    private long checksumNs;
    public long checksumNs() { return checksumNs; }
    private final Connection db;

    public ModuleCache(Path file) throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
        try (var s = db.createStatement()) {
            db.setAutoCommit(false);
            s.execute("CREATE TABLE IF NOT EXISTS module_cache(id TEXT PRIMARY KEY, hash TEXT NOT NULL, payload BLOB NOT NULL)");
        } catch (SQLException e) {
            db.close();
            throw e;
        }
    }

    public static String key(Path root, String split, SortedMap<Path, byte[]> sources,
                             SortedMap<String,SortedSet<String>> graph) throws IOException {
        var files = new TreeMap<String,String>();
        sources.forEach((p,b) -> files.put(root.relativize(p).toString().replace('\\','/'), Facts.digest(b)));
        return Facts.digest(JSON.writeValueAsBytes(List.of(FRONTEND_VERSION, Facts.VERSION, split,
                Runtime.version().toString(), System.getProperty("java.vendor"), "UTF-8/no-classpath/no-proc", graph, files)));
    }

    public byte[] read(String key) throws SQLException, IOException {
        try (var q = db.prepareStatement("SELECT hash,payload FROM module_cache WHERE id=?")) {
            q.setString(1, key);
            var rows = q.executeQuery();
            if (!rows.next()) return null;
            byte[] data = rows.getBytes(2);
            long start = System.nanoTime();
            boolean valid = Facts.digest(data).equals(rows.getString(1));
            checksumNs += System.nanoTime() - start;
            if (!valid) return null;
            return data;
        }
    }

    public void put(String key, byte[] data) throws SQLException {
        try (var s = db.prepareStatement("INSERT OR REPLACE INTO module_cache VALUES(?,?,?)")) {
            s.setString(1, key);
            s.setString(2, Facts.digest(data));
            s.setBytes(3, data);
            s.executeUpdate();
        }
    }

    public void commit() throws SQLException { db.commit(); }

    @Override public void close() throws SQLException {
        try { db.rollback(); } finally { db.close(); }
    }
}
