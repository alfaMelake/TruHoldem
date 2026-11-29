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
import liquibase.changelog.ChangeSet;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * Migration 26, pot settlement, run by the real changelog over a database from before it: the
 * money each seat has in the hand, the permanent settlement records, a hand history's runouts,
 * and the side-pot tables nothing ever wrote -- dropped only when empty, never with rows in them.
 */
@DisplayName("Migration 26: pot settlement")
class PotSettlementMigrationTest {

    private static final String FIRST = "26-hand-money";
    private static final String SCHEMA = "PUBLIC";
    private static final List<String> LEGACY = List.of(
            "sidepot_eligible_players", "side_pots", "side_pot_eligible_player_ids", "game_side_pots");

    private Connection connection;
    private Liquibase liquibase;

    @BeforeEach
    void migrateToTheVersionBefore() throws Exception {
        connection = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE", "sa", "");
        liquibase = new Liquibase("db/changelog/db.changelog-master.xml", new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
        List<String> ids = unrun();
        assertThat(ids).contains(FIRST);
        liquibase.update(ids.indexOf(FIRST), "");
        connection.setAutoCommit(true);
        assertThat(LEGACY).allSatisfy(table -> assertThat(tableExists(table)).as(table + " before 26").isTrue());
    }

    @AfterEach
    void close() throws Exception {
        connection.close();
    }

    private void migrate() throws Exception {
        liquibase.update("");
        connection.setAutoCommit(true);
    }

    private List<String> unrun() throws Exception {
        return liquibase.listUnrunChangeSets(new Contexts(), new LabelExpression()).stream().map(ChangeSet::getId).toList();
    }

    @Test
    @DisplayName("gives every existing seat no money in the hand, and every existing hand history one runout")
    void existingRowsGetDefaults() throws Exception {
        UUID game = insert("poker_games", Map.of());
        UUID seat = insert("players", Map.of("game_id", game));
        UUID hand = insert("hand_histories", Map.of());

        migrate();

        assertThat(number("SELECT dead_in_hand FROM players WHERE id = ?", seat)).isZero();
        assertThat(number("SELECT refunded_in_hand FROM players WHERE id = ?", seat)).isZero();
        assertThat(number("SELECT runout_count FROM hand_histories WHERE id = ?", hand)).isEqualTo(1);
        assertThat(columnsOf("players")).containsEntry("dead_in_hand", false).containsEntry("refunded_in_hand", false);
        assertThat(columnsOf("hand_histories")).containsEntry("runout_count", false);
    }

    @Test
    @DisplayName("creates the settlement records: one per table and hand, and their parts go with them")
    void settlementRecords() throws Exception {
        migrate();
        UUID game = UUID.randomUUID();
        UUID settlement = insert("hand_settlements", Map.of("game_id", game, "hand_number", 1));
        assertThatThrownBy(() -> insert("hand_settlements", Map.of("game_id", game, "hand_number", 1)))
                .as("the same hand settled twice").isInstanceOf(SQLException.class);
        insert("hand_settlements", Map.of("game_id", game, "hand_number", 2));

        for (String part : List.of("hand_settlement_seats", "hand_settlement_refunds", "hand_settlement_pots",
                "hand_settlement_payouts", "hand_settlement_runs")) {
            insert(part, Map.of("settlement_id", settlement, "entry_order", 0));
            assertThatThrownBy(() -> insert(part, Map.of("settlement_id", settlement, "entry_order", 0)))
                    .as(part + " entry 0 twice").isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> insert(part, Map.of("settlement_id", UUID.randomUUID(), "entry_order", 0)))
                    .as(part + " without its settlement").isInstanceOf(SQLException.class);
        }
        execute("DELETE FROM hand_settlements WHERE id = ?", settlement);
        for (String part : List.of("hand_settlement_seats", "hand_settlement_refunds", "hand_settlement_pots",
                "hand_settlement_payouts", "hand_settlement_runs")) {
            assertThat(number("SELECT COUNT(*) FROM " + part + " WHERE settlement_id = ?", settlement)).as(part).isZero();
        }
        assertThat(columnsOf("hand_settlements")).containsKeys("game_id", "hand_number", "tournament_id",
                "settled_at", "outcome", "button_seat", "run_count", "total_in_pot", "total_refunded",
                "total_rake", "total_paid", "summary");
        assertThat(columnsOf("hand_settlement_payouts")).containsKeys("run_number", "pot_index", "player_id",
                "amount", "hand_description");
        assertThat(unrun()).isEmpty();
    }

    @Test
    @DisplayName("drops the side-pot tables nothing ever wrote")
    void dropsEmptyLegacyTables() throws Exception {
        migrate();

        assertThat(LEGACY).allSatisfy(table -> assertThat(tableExists(table)).as(table).isFalse());
        assertThat(unrun()).isEmpty();
    }

    @Test
    @DisplayName("keeps a side-pot table that holds rows, and drops it once it is empty on a later start-up")
    void keepsLegacyRows() throws Exception {
        long pot = insertSidePot();
        execute("INSERT INTO sidepot_eligible_players (sidepot_id, player_id) VALUES (?, ?)", pot, UUID.randomUUID());

        migrate();

        // Nothing is deleted: both tables and their rows are still there, and the changes
        // that would have dropped them wait for the next start-up.
        assertThat(tableExists("side_pots")).isTrue();
        assertThat(tableExists("sidepot_eligible_players")).isTrue();
        assertThat(number("SELECT COUNT(*) FROM side_pots")).isEqualTo(1);
        assertThat(number("SELECT COUNT(*) FROM sidepot_eligible_players")).isEqualTo(1);
        assertThat(tableExists("game_side_pots")).isFalse();
        assertThat(tableExists("side_pot_eligible_player_ids")).isFalse();
        assertThat(unrun()).containsExactly("26-drop-sidepot-eligible-players", "26-drop-side-pots");
        // Everything else in 26 ran: the settlement tables are there.
        assertThat(tableExists("hand_settlements")).isTrue();

        assertThat(changeLog()).doesNotContainKeys("26-drop-sidepot-eligible-players", "26-drop-side-pots")
                .containsEntry("26-drop-game-side-pots", "EXECUTED");

        execute("DELETE FROM sidepot_eligible_players");
        execute("DELETE FROM side_pots");
        startUpAgain();

        assertThat(tableExists("side_pots")).isFalse();
        assertThat(tableExists("sidepot_eligible_players")).isFalse();
        assertThat(changeLog()).containsEntry("26-drop-sidepot-eligible-players", "EXECUTED")
                .containsEntry("26-drop-side-pots", "EXECUTED");
        assertThat(unrun()).isEmpty();
    }

    /**
     * A later start-up of the server: a new Liquibase, reading what has run from the database
     * as a new process does. (One Liquibase run twice remembers the changes it skipped as seen,
     * and would not record them when they did run.)
     */
    private void startUpAgain() throws Exception {
        liquibase = new Liquibase("db/changelog/db.changelog-master.xml", new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
        migrate();
    }

    /** What the database's own change log records of migration 26's drops: id, and how it ran. */
    private Map<String, String> changeLog() throws SQLException {
        Map<String, String> ran = new LinkedHashMap<>();
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT id, exectype FROM databasechangelog WHERE id LIKE '26-drop-%'");
             ResultSet rows = query.executeQuery()) {
            while (rows.next()) {
                ran.put(rows.getString(1), rows.getString(2));
            }
        }
        return ran;
    }

    // ---------------------------------------------------------------- rows --

    private long insertSidePot() throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO side_pots (amount, contribution_per_player) VALUES (100, 50)",
                java.sql.Statement.RETURN_GENERATED_KEYS)) {
            insert.executeUpdate();
            try (ResultSet keys = insert.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    private boolean tableExists(String table) throws SQLException {
        try (ResultSet tables = connection.getMetaData().getTables(null, SCHEMA, table.toUpperCase(), null)) {
            return tables.next();
        }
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

    private void execute(String sql, Object... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            statement.executeUpdate();
        }
    }

    private long number(String sql, Object... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            try (ResultSet result = statement.executeQuery()) {
                assertThat(result.next()).as(sql).isTrue();
                return result.getLong(1);
            }
        }
    }

    /** Each column of a table, and whether it may be empty. */
    private Map<String, Boolean> columnsOf(String table) throws SQLException {
        Map<String, Boolean> columns = new LinkedHashMap<>();
        try (ResultSet rows = connection.getMetaData().getColumns(null, SCHEMA, table.toUpperCase(), null)) {
            while (rows.next()) {
                columns.put(rows.getString("COLUMN_NAME").toLowerCase(),
                        rows.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls);
            }
        }
        return columns;
    }
}
