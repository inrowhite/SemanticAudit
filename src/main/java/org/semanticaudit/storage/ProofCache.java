package org.semanticaudit.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.semanticaudit.ir.Facts;
import org.semanticaudit.verification.ProtocolVerifier;
import org.semanticaudit.verification.ProtocolVerifier.*;

public final class ProofCache {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int ENGINE = 5;
    private final Path root;
    private int hits;
    private int misses;

    public ProofCache(Path root) { this.root = root; }
    public int hits() { return hits; }
    public int misses() { return misses; }

    public List<Proof> check(Job job) throws IOException {
        if (root == null) return new ProtocolVerifier().check(job);
        String key = Facts.digest(JSON.writeValueAsBytes(List.of(ENGINE, Facts.VERSION, Runtime.version().toString(), job)));
        Files.createDirectories(root);
        Path file = root.resolve("proofs.db");
        if (Files.isSymbolicLink(file)) throw new IOException("Unexpected cache link");
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
             var ddl = db.createStatement()) {
            ddl.execute("CREATE TABLE IF NOT EXISTS proof(id TEXT PRIMARY KEY, digest TEXT NOT NULL, payload BLOB NOT NULL)");
            try (var read = db.prepareStatement("SELECT digest, payload FROM proof WHERE id=?")) {
                read.setString(1, key);
                var rs = read.executeQuery();
                if (rs.next() && Facts.digest(rs.getBytes(2)).equals(rs.getString(1))) {
                    var result = JSON.readValue(rs.getBytes(2), Proof[].class);
                    hits++;
                    return List.of(result);
                }
            }
            misses++;
            var result = new ProtocolVerifier().check(job);
            byte[] bytes = JSON.writeValueAsBytes(result);
            // A single autocommit statement publishes the complete verified payload.
            try (var write = db.prepareStatement("INSERT OR REPLACE INTO proof VALUES(?,?,?)")) {
                write.setString(1, key);
                write.setString(2, Facts.digest(bytes));
                write.setBytes(3, bytes);
                write.executeUpdate();
            }
            return result;
        } catch (SQLException e) {
            throw new IOException("Verification cache failure", e);
        }
    }
}
