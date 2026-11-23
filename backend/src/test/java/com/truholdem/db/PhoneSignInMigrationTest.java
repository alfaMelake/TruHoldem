package com.truholdem.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * The migration that removes every account, run by the real changelog over a database
 * with something in every table -- so a table it forgot, or a key that would stop it half
 * way, shows here rather than on the server.
 */
@DisplayName("Migration 20: accounts sign in by phone")
class PhoneSignInMigrationTest {

    private static final String MIGRATION = "20-remove-accounts-and-sign-in-by-phone";

    /** The room's own, which outlive its players. */
    private static final Set<String> KEPT = Set.of("roles", "achievements");

    /** Liquibase's own record of what has run. */
    private static final Set<String> LIQUIBASE = Set.of("databasechangelog", "databasechangeloglock");

    private static final String SCHEMA = "PUBLIC";

    private Connection connection;
    private Liquibase liquibase;

    @BeforeEach
    void migrateToTheVersionBefore() throws Exception {
        connection = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE", "sa", "");
        liquibase = new Liquibase("db/changelog/db.changelog-master.xml", new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));

        List<String> ids = liquibase.listUnrunChangeSets(new Contexts(), new LabelExpression()).stream()
                .map(changeSet -> changeSet.getId()).toList();
        assertThat(ids).contains(MIGRATION);
        liquibase.update(ids.indexOf(MIGRATION), "");
    }

    @AfterEach
    void close() throws Exception {
        connection.close();
    }

    @Test
    @DisplayName("removes every account and all that belongs to one, and keeps what is the room's")
    void removesEveryAccount() throws Exception {
        Map<String, Integer> before = fillEveryTable();
        assertThat(before).containsKeys("users", "players", "poker_games", "tournaments", "hand_histories");
        assertThat(before.values()).allMatch(rows -> rows > 0);

        migrate();

        Map<String, Integer> left = rowCounts();
        left.values().removeIf(rows -> rows == 0);
        assertThat(left.keySet()).containsExactlyInAnyOrderElementsOf(KEPT);
        assertThat(left.get("roles")).isEqualTo(before.get("roles"));
        assertThat(left.get("achievements")).isEqualTo(before.get("achievements"));
    }

    @Test
    @DisplayName("needs a phone number and a password of every account, and has nowhere for an email")
    void accountsHavePhoneNumbers() throws Exception {
        migrate();

        Map<String, Boolean> columns = columnsOf("users");
        assertThat(columns).containsEntry("phone_number", false).containsEntry("password_hash", false);
        assertThat(columns).doesNotContainKeys("email", "is_email_verified", "oauth_provider", "oauth_id");

        insertAccount("abebe", "+251911234567");
        assertThatThrownBy(() -> insertAccount("kebede", "+251911234567"))
                .as("one account to a number").isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> insertAccount("almaz", null))
                .as("no account without a number").isInstanceOf(SQLException.class);
        insertAccount("almaz", "+251711234567");
    }

    @Test
    @DisplayName("is safe on a database with nobody in it")
    void runsOnAnEmptyDatabase() throws Exception {
        migrate();

        assertThat(rowCounts().get("roles")).isEqualTo(2);
        assertThat(liquibase.listUnrunChangeSets(new Contexts(), new LabelExpression())).isEmpty();
    }

    private void migrate() throws Exception {
        liquibase.update("");
        connection.setAutoCommit(true);
    }

    private void insertAccount(String username, String phoneNumber) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO users (id, username, phone_number, password_hash, is_active, created_at, updated_at) "
                        + "VALUES (?, ?, ?, 'hash', true, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)")) {
            insert.setObject(1, UUID.randomUUID());
            insert.setString(2, username);
            insert.setString(3, phoneNumber);
            insert.executeUpdate();
        }
    }

    // ------------------------------------------------ a row in every table --

    /** Puts a row in every table, each pointing at the rows of the tables it refers to. */
    private Map<String, Integer> fillEveryTable() throws SQLException {
        connection.setAutoCommit(true);
        Map<String, Map<String, Object>> rows = new HashMap<>();
        List<String> waiting = new ArrayList<>(tables());
        while (!waiting.isEmpty()) {
            int before = waiting.size();
            for (String table : List.copyOf(waiting)) {
                Map<String, String[]> keys = foreignKeys(table);
                boolean ready = keys.values().stream()
                        .allMatch(to -> to[0].equals(table) || rows.containsKey(to[0]));
                if (ready) {
                    rows.put(table, insertRow(table, keys, rows));
                    waiting.remove(table);
                }
            }
            assertThat(waiting.size()).as("tables that refer to each other: %s", waiting).isLessThan(before);
        }
        return rowCounts();
    }

    private Map<String, Object> insertRow(String table, Map<String, String[]> keys,
                                          Map<String, Map<String, Object>> rows) throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        try (ResultSet columns = connection.getMetaData().getColumns(null, SCHEMA, table.toUpperCase(), null)) {
            while (columns.next()) {
                String name = columns.getString("COLUMN_NAME").toLowerCase();
                if ("YES".equals(columns.getString("IS_AUTOINCREMENT"))) continue;
                String[] to = keys.get(name);
                values.put(name, to != null && rows.containsKey(to[0])
                        ? rows.get(to[0]).get(to[1])
                        : valueFor(table, columns.getInt("DATA_TYPE"), columns.getInt("COLUMN_SIZE"),
                                columns.getString("TYPE_NAME")));
            }
        }
        String names = String.join(", ", values.keySet());
        String marks = String.join(", ", values.keySet().stream().map(name -> "?").toList());
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO " + table + " (" + names + ") VALUES (" + marks + ")", Statement.RETURN_GENERATED_KEYS)) {
            int i = 1;
            for (Object value : values.values()) {
                insert.setObject(i++, value);
            }
            insert.executeUpdate();
            try (ResultSet generated = insert.getGeneratedKeys()) {
                if (generated.next()) values.putIfAbsent("id", generated.getObject(1));
            }
        }
        return values;
    }

    private Object valueFor(String table, int type, int size, String typeName) {
        return switch (type) {
            case Types.VARCHAR, Types.CHAR, Types.CLOB, Types.LONGVARCHAR ->
                    (table + UUID.randomUUID()).substring(0, Math.min(Math.max(1, size), 8));
            case Types.INTEGER, Types.SMALLINT, Types.TINYINT -> 1;
            case Types.BIGINT -> 1L;
            case Types.DECIMAL, Types.NUMERIC -> BigDecimal.ONE;
            case Types.DOUBLE, Types.FLOAT, Types.REAL -> 1.0;
            case Types.BOOLEAN, Types.BIT -> false;
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> Timestamp.from(Instant.now());
            default -> {
                if (typeName.equalsIgnoreCase("uuid")) yield UUID.randomUUID();
                throw new IllegalStateException("No value for a " + typeName + " in " + table);
            }
        };
    }

    // --------------------------------------------------- reading the schema --

    private List<String> tables() throws SQLException {
        List<String> names = new ArrayList<>();
        try (ResultSet tables = connection.getMetaData().getTables(null, SCHEMA, null, new String[] { "TABLE", "BASE TABLE" })) {
            while (tables.next()) {
                String name = tables.getString("TABLE_NAME").toLowerCase();
                if (!LIQUIBASE.contains(name)) names.add(name);
            }
        }
        return names;
    }

    /** Column to the table and column it refers to. */
    private Map<String, String[]> foreignKeys(String table) throws SQLException {
        Map<String, String[]> keys = new HashMap<>();
        DatabaseMetaData metadata = connection.getMetaData();
        try (ResultSet imported = metadata.getImportedKeys(null, SCHEMA, table.toUpperCase())) {
            while (imported.next()) {
                keys.put(imported.getString("FKCOLUMN_NAME").toLowerCase(),
                        new String[] { imported.getString("PKTABLE_NAME").toLowerCase(), imported.getString("PKCOLUMN_NAME").toLowerCase() });
            }
        }
        return keys;
    }

    private Map<String, Integer> rowCounts() throws SQLException {
        Map<String, Integer> counts = new TreeMap<>();
        for (String table : tables()) {
            try (Statement statement = connection.createStatement();
                 ResultSet count = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
                count.next();
                counts.put(table, count.getInt(1));
            }
        }
        return counts;
    }

    /** Column to whether it may be empty. */
    private Map<String, Boolean> columnsOf(String table) throws SQLException {
        Map<String, Boolean> columns = new HashMap<>();
        try (ResultSet found = connection.getMetaData().getColumns(null, SCHEMA, table.toUpperCase(), null)) {
            while (found.next()) {
                columns.put(found.getString("COLUMN_NAME").toLowerCase(), found.getInt("NULLABLE") == DatabaseMetaData.columnNullable);
            }
        }
        return columns;
    }
}
