package com.truholdem.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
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
 * Migration 29, the wallet, run by the real changelog over a database from before it: the ledger
 * and request tables appear, and the keys that keep money from being posted, credited or paid
 * twice are enforced by the database itself.
 */
@DisplayName("Migration 29: wallet and ledger")
class WalletLedgerMigrationTest {

    private static final String FIRST = "29-ledger-accounts";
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
                .map(ChangeSet::getId).toList();
        assertThat(ids).contains(FIRST);
        liquibase.update(ids.indexOf(FIRST), "");
        connection.setAutoCommit(true);
        assertThat(tableExists("ledger_accounts")).isFalse();
    }

    @AfterEach
    void close() throws Exception {
        connection.close();
    }

    @Test
    @DisplayName("creates every wallet table, and nothing is left to run")
    void createsTables() throws Exception {
        liquibase.update("");
        for (String table : List.of("ledger_accounts", "ledger_transactions", "ledger_entries", "deposit_requests",
                "payment_evidence", "withdrawal_requests", "payment_request_events", "platform_settings",
                "reconciliation_runs", "reconciliation_issues")) {
            assertThat(tableExists(table)).as(table).isTrue();
        }
        // The PostgreSQL-only trigger that makes the ledger append-only is skipped here, not left waiting.
        assertThat(liquibase.listUnrunChangeSets(new Contexts(), new LabelExpression())).isEmpty();
    }

    @Test
    @DisplayName("the database refuses a second account for the same key, and a second transaction under one idempotency key")
    void ledgerKeys() throws Exception {
        liquibase.update("");
        execute("INSERT INTO ledger_accounts (id, account_key, account_type, balance, version, created_at) "
                + "VALUES (?, 'HOUSE_RAKE', 'HOUSE_RAKE', 0, 0, CURRENT_TIMESTAMP)", UUID.randomUUID());
        assertThatThrownBy(() -> execute("INSERT INTO ledger_accounts (id, account_key, account_type, balance, version, created_at) "
                + "VALUES (?, 'HOUSE_RAKE', 'HOUSE_RAKE', 0, 0, CURRENT_TIMESTAMP)", UUID.randomUUID()))
                .isInstanceOf(SQLException.class).hasMessageContaining("UK_LEDGER_ACCOUNTS_KEY");

        execute("INSERT INTO ledger_transactions (id, kind, idempotency_key, created_at, business_date) "
                + "VALUES (?, 'RAKE', 'rake:t:1', CURRENT_TIMESTAMP, CURRENT_DATE)", UUID.randomUUID());
        assertThatThrownBy(() -> execute("INSERT INTO ledger_transactions (id, kind, idempotency_key, created_at, business_date) "
                + "VALUES (?, 'RAKE', 'rake:t:1', CURRENT_TIMESTAMP, CURRENT_DATE)", UUID.randomUUID()))
                .isInstanceOf(SQLException.class).hasMessageContaining("UK_LEDGER_TX_IDEMPOTENCY");

        assertThatThrownBy(() -> execute("INSERT INTO ledger_entries (id, transaction_id, account_id, amount, entry_order) "
                + "VALUES (?, ?, ?, 5, 0)", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))
                .as("an entry for a transaction that does not exist").isInstanceOf(SQLException.class);
    }

    @Test
    @DisplayName("one payment can be approved once, and one payout reference recorded once")
    void paymentKeys() throws Exception {
        liquibase.update("");
        insertDeposit("DEP-AAAAAAAA", "TELEBIRR:TX1");
        insertDeposit("DEP-BBBBBBBB", null);
        insertDeposit("DEP-CCCCCCCC", null);
        assertThatThrownBy(() -> insertDeposit("DEP-DDDDDDDD", "TELEBIRR:TX1"))
                .isInstanceOf(SQLException.class).hasMessageContaining("UK_WALLET_DEPOSIT_PAYMENT");
        assertThatThrownBy(() -> insertDeposit("DEP-AAAAAAAA", null))
                .isInstanceOf(SQLException.class).hasMessageContaining("UK_WALLET_DEPOSIT_REFERENCE");
    }

    private void insertDeposit(String reference, String approvedKey) throws SQLException {
        execute("INSERT INTO deposit_requests (id, reference, user_id, username, method, amount, provider_reference, "
                + "status, approved_payment_key, created_at, updated_at, version) VALUES (?, ?, ?, 'pat', 'TELEBIRR', "
                + "100, 'TX1', 'PENDING', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                UUID.randomUUID(), reference, UUID.randomUUID(), approvedKey);
    }

    private boolean tableExists(String table) throws SQLException {
        try (ResultSet tables = connection.getMetaData().getTables(null, SCHEMA, table.toUpperCase(), null)) {
            return tables.next();
        }
    }

    private void execute(String sql, Object... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            statement.executeUpdate();
        }
    }
}
