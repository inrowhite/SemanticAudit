package org.semanticaudit.storage;

import java.nio.file.Path;
import java.sql.*;
import java.util.List;

public final class SnapshotStore {
    public void save(Path file, String id, String split, List<String> records) throws SQLException {
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
             Statement sql = db.createStatement()) {
            sql.execute("PRAGMA foreign_keys=ON");
            db.setAutoCommit(false);
            try {
                migrate(sql);
                try (var insert = db.prepareStatement("INSERT INTO snapshot VALUES(?,?,?) ON CONFLICT(id) DO NOTHING")) {
                    insert.setString(1, id);
                    insert.setString(2, split);
                    insert.setString(3, Runtime.version().toString());
                    if (insert.executeUpdate() == 1) insertFiles(db, id, records);
                }
                db.commit();
            } catch (SQLException e) {
                db.rollback();
                throw e;
            }
        }
    }

    private void migrate(Statement sql) throws SQLException {
        int version;
        try (var rs = sql.executeQuery("PRAGMA user_version")) {
            version = rs.getInt(1);
        }
        if (version == 1) return;
        if (version != 0) throw new SQLException("Unsupported schema version " + version);
        sql.execute("CREATE TABLE snapshot(id TEXT PRIMARY KEY, split TEXT NOT NULL, jdk TEXT NOT NULL)");
        sql.execute("""
                CREATE TABLE file(snapshot_id TEXT REFERENCES snapshot(id), path TEXT NOT NULL,
                  facts TEXT NOT NULL CHECK(json_valid(facts)), PRIMARY KEY(snapshot_id,path))
                """);
        sql.execute("""
                CREATE VIEW method AS SELECT snapshot_id,file.path,m.value AS fact,
                  json_extract(m.value,'$.id') AS id FROM file,json_each(facts,'$.methods') m
                """);
        sql.execute("""
                CREATE VIEW call AS SELECT snapshot_id,file.path,c.value AS fact,
                  json_extract(c.value,'$.caller') AS caller, json_extract(c.value,'$.target') AS target
                  FROM file,json_each(facts,'$.calls') c
                """);
        sql.execute("PRAGMA user_version=1");
    }

    private void insertFiles(Connection db, String id, List<String> records) throws SQLException {
        try (var insert = db.prepareStatement("INSERT INTO file VALUES(?,json_extract(?,'$.path'),?)")) {
            for (String json : records) {
                insert.setString(1, id);
                insert.setString(2, json);
                insert.setString(3, json);
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }
}
