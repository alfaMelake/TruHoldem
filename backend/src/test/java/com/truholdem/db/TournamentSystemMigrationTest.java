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
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * Migration 25, the tournament system, run by the real changelog over a database holding
 * tournaments from before it: the formats that went away, antes that were not the big blind,
 * and entries that predate re-entry. And the keys it adds, tried directly against the tables.
 */
@DisplayName("Migration 25: the tournament system")
class TournamentSystemMigrationTest {

    private static final String FIRST = "25-tournament-settings";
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
        assertThat(ids).contains(FIRST);
        liquibase.update(ids.indexOf(FIRST), "");
        connection.setAutoCommit(true);
    }

    @AfterEach
    void close() throws Exception {
        connection.close();
    }

    private void migrate() throws Exception {
        liquibase.update("");
        connection.setAutoCommit(true);
    }

    @Test
    @DisplayName("turns knockout and multi-table tournaments into freezeouts, and withdrawn entries into eliminated ones")
    void formats() throws Exception {
        UUID knockout = tournament("BOUNTY", "REGISTERING");
        UUID multi = tournament("MULTI_TABLE", "RUNNING");
        UUID rebuy = tournament("REBUY", "RUNNING");
        UUID withdrawn = registration(knockout, UUID.randomUUID(), "WITHDRAWN");

        migrate();

        assertThat(text("SELECT tournament_type FROM tournaments WHERE id = ?", knockout)).isEqualTo("FREEZEOUT");
        assertThat(text("SELECT tournament_type FROM tournaments WHERE id = ?", multi)).isEqualTo("FREEZEOUT");
        assertThat(text("SELECT tournament_type FROM tournaments WHERE id = ?", rebuy)).isEqualTo("REBUY");
        assertThat(text("SELECT status FROM tournament_registrations WHERE id = ?", withdrawn)).isEqualTo("ELIMINATED");
    }

    @Test
    @DisplayName("cuts a Sit & Go not yet started to one table of six, unless more than six have registered or it is running")
    void sitAndGoSixSeats() throws Exception {
        UUID waiting = insert("tournaments", Map.of("tournament_type", "SIT_AND_GO", "status", "REGISTERING",
                "seats_per_table", 9, "max_players", 9, "min_players", 9));
        for (int i = 0; i < 4; i++) registration(waiting, UUID.randomUUID(), "REGISTERED");
        UUID crowded = insert("tournaments", Map.of("tournament_type", "SIT_AND_GO", "status", "REGISTERING",
                "seats_per_table", 9, "max_players", 9, "min_players", 9));
        for (int i = 0; i < 7; i++) registration(crowded, UUID.randomUUID(), "REGISTERED");
        UUID running = insert("tournaments", Map.of("tournament_type", "SIT_AND_GO", "status", "RUNNING",
                "seats_per_table", 9, "max_players", 9, "min_players", 9));
        UUID ring = insert("tournaments", Map.of("tournament_type", "FREEZEOUT", "status", "REGISTERING",
                "seats_per_table", 9, "max_players", 27, "min_players", 2));

        migrate();

        String seats = "SELECT seats_per_table FROM tournaments WHERE id = ?";
        assertThat(number(seats, waiting)).isEqualTo(6);
        assertThat(number("SELECT max_players FROM tournaments WHERE id = ?", waiting)).isEqualTo(6);
        assertThat(number("SELECT min_players FROM tournaments WHERE id = ?", waiting)).isEqualTo(6);
        assertThat(number(seats, crowded)).isEqualTo(9);
        assertThat(number(seats, running)).isEqualTo(9);
        assertThat(number(seats, ring)).isEqualTo(9);
        assertThat(number("SELECT max_players FROM tournaments WHERE id = ?", ring)).isEqualTo(27);
    }

    @Test
    @DisplayName("gives a tournament not yet started a big blind ante equal to the big blind, and leaves a running one alone")
    void antes() throws Exception {
        UUID waiting = tournament("FREEZEOUT", "REGISTERING");
        UUID running = tournament("FREEZEOUT", "RUNNING");
        blindLevel(waiting, 1, 10, 20, 0);
        blindLevel(waiting, 2, 50, 100, 10);
        blindLevel(running, 2, 50, 100, 10);

        migrate();

        assertThat(number("SELECT ante FROM tournament_blind_levels WHERE tournament_id = ? AND level = 1", waiting)).isZero();
        assertThat(number("SELECT ante FROM tournament_blind_levels WHERE tournament_id = ? AND level = 2", waiting)).isEqualTo(100);
        assertThat(number("SELECT ante FROM tournament_blind_levels WHERE tournament_id = ? AND level = 2", running)).isEqualTo(10);
    }

    @Test
    @DisplayName("numbers every existing entry 1, and marks the ones still in as each player's active entry")
    void entries() throws Exception {
        UUID t = tournament("FREEZEOUT", "RUNNING");
        UUID playing = registration(t, UUID.randomUUID(), "PLAYING");
        UUID out = registration(t, UUID.randomUUID(), "ELIMINATED");

        migrate();

        assertThat(number("SELECT entry_number FROM tournament_registrations WHERE id = ?", playing)).isEqualTo(1);
        assertThat(number("SELECT active_entry FROM tournament_registrations WHERE id = ?", playing)).isEqualTo(1);
        assertThat(number("SELECT entry_number FROM tournament_registrations WHERE id = ?", out)).isEqualTo(1);
        assertThat(nullable("SELECT active_entry FROM tournament_registrations WHERE id = ?", out)).isNull();
        assertThat(number("SELECT prize_withheld FROM tournament_registrations WHERE id = ?", playing)).isZero();
    }

    @Test
    @DisplayName("lets a player hold one active entry at a time, and re-enter once that one is out")
    void oneActiveEntry() throws Exception {
        migrate();
        UUID t = tournament("REENTRY", "LATE_REGISTRATION");
        UUID player = UUID.randomUUID();
        UUID first = registration(t, player, "PLAYING", Map.of("entry_number", 1, "active_entry", 1));

        assertThatThrownBy(() -> registration(t, player, "PLAYING", Map.of("entry_number", 2, "active_entry", 1)))
                .as("a second active entry").isInstanceOf(SQLException.class);

        execute("UPDATE tournament_registrations SET status = 'ELIMINATED', active_entry = NULL WHERE id = ?", first);
        registration(t, player, "PLAYING", Map.of("entry_number", 2, "active_entry", 1));

        assertThatThrownBy(() -> registration(t, player, "ELIMINATED", Map.of("entry_number", 2)))
                .as("the same entry number twice").isInstanceOf(SQLException.class);
        // Entries that are out hold no active mark, so any number of them stand side by side.
        registration(t, player, "ELIMINATED", Map.of("entry_number", 3));
        assertThat(number("SELECT COUNT(*) FROM tournament_registrations WHERE tournament_id = ?", t)).isEqualTo(3);
    }

    @Test
    @DisplayName("numbers each tournament's events once, keeps one waiting-list place a player, and records audits")
    void eventsWaitlistAndAudit() throws Exception {
        migrate();
        UUID t = tournament("FREEZEOUT", "REGISTERING");
        insert("tournament_events", Map.of("tournament_id", t, "sequence", 1L, "type", "PLAYER_REGISTERED"));
        assertThatThrownBy(() -> insert("tournament_events", Map.of("tournament_id", t, "sequence", 1L, "type", "LEVEL_UP")))
                .as("event 1 twice").isInstanceOf(SQLException.class);
        insert("tournament_events", Map.of("tournament_id", t, "sequence", 2L, "type", "LEVEL_UP"));

        UUID waiting = UUID.randomUUID();
        insert("tournament_waitlist", Map.of("tournament_id", t, "player_id", waiting));
        assertThatThrownBy(() -> insert("tournament_waitlist", Map.of("tournament_id", t, "player_id", waiting)))
                .as("waiting twice").isInstanceOf(SQLException.class);

        insert("admin_audit_log", Map.of("tournament_id", t, "action", "TOURNAMENT_PAUSED"));
        assertThat(number("SELECT COUNT(*) FROM admin_audit_log WHERE tournament_id = ?", t)).isEqualTo(1);
        assertThat(columnsOf("hand_histories")).containsKey("tournament_id");
        assertThat(columnsOf("poker_games")).containsKey("hand_ended_at");
        assertThat(liquibase.listUnrunChangeSets(new Contexts(), new LabelExpression())).isEmpty();
    }

    // ---------------------------------------------------------------- rows --

    private UUID tournament(String type, String status) throws SQLException {
        return insert("tournaments", Map.of("tournament_type", type, "status", status));
    }

    private void blindLevel(UUID tournament, int level, int smallBlind, int bigBlind, int ante) throws SQLException {
        insert("tournament_blind_levels", Map.of("tournament_id", tournament, "level", level,
                "level_order", level - 1, "small_blind", smallBlind, "big_blind", bigBlind, "ante", ante));
    }

    private UUID registration(UUID tournament, UUID player, String status) throws SQLException {
        return registration(tournament, player, status, Map.of());
    }

    private UUID registration(UUID tournament, UUID player, String status, Map<String, Object> more) throws SQLException {
        Map<String, Object> values = new HashMap<>(more);
        values.put("tournament_id", tournament);
        values.put("player_id", player);
        values.put("status", status);
        return insert("tournament_registrations", values);
    }

    /**
     * Inserts a row with the values given, and something of the right type in every other
     * column that has no default. Columns that may be empty and are not given are left empty.
     */
    private UUID insert(String table, Map<String, Object> given) throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        UUID id = UUID.randomUUID();
        try (ResultSet columns = connection.getMetaData().getColumns(null, SCHEMA, table.toUpperCase(), null)) {
            while (columns.next()) {
                String name = columns.getString("COLUMN_NAME").toLowerCase();
                if ("YES".equals(columns.getString("IS_AUTOINCREMENT"))) continue;
                if (given.containsKey(name)) {
                    values.put(name, given.get(name));
                } else if (name.equals("id")) {
                    values.put(name, id);
                } else if (columns.getInt("NULLABLE") == DatabaseMetaData.columnNoNulls && columns.getString("COLUMN_DEF") == null) {
                    values.put(name, valueFor(table, columns.getInt("DATA_TYPE"), columns.getInt("COLUMN_SIZE"),
                            columns.getString("TYPE_NAME")));
                }
            }
        }
        String names = String.join(", ", values.keySet());
        String marks = String.join(", ", values.keySet().stream().map(name -> "?").toList());
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO " + table + " (" + names + ") VALUES (" + marks + ")")) {
            int i = 1;
            for (Object value : values.values()) {
                insert.setObject(i++, value);
            }
            insert.executeUpdate();
        }
        Object stored = values.get("id");
        return stored instanceof UUID uuid ? uuid : id;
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

    // ------------------------------------------------------------- reading --

    private String text(String sql, UUID id) throws SQLException {
        return (String) nullable(sql, id);
    }

    private long number(String sql, UUID id) throws SQLException {
        return ((Number) nullable(sql, id)).longValue();
    }

    private Object nullable(String sql, UUID id) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(sql)) {
            query.setObject(1, id);
            try (ResultSet row = query.executeQuery()) {
                assertThat(row.next()).as(sql).isTrue();
                return row.getObject(1);
            }
        }
    }

    private void execute(String sql, UUID id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            statement.executeUpdate();
        }
    }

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
