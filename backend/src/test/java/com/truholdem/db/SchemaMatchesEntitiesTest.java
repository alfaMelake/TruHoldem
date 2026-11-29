package com.truholdem.db;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.truholdem.config.TestConfig;
import com.truholdem.config.TestSecurityConfig;

/**
 * The database the changelog builds is the one the entities expect -- as production starts:
 * every migration run by Liquibase on an empty database, then Hibernate validating each
 * entity against it ({@code ddl-auto=validate}). A column a migration forgot, or made a
 * different type, fails here instead of stopping the server on deploy.
 *
 * <p>H2 in PostgreSQL mode stands in for PostgreSQL.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:schema_check;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;"
                + "DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE",
        "spring.liquibase.enabled=true",
        "spring.liquibase.change-log=classpath:db/changelog/db.changelog-master.xml",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@ActiveProfiles("test")
@Import({ TestConfig.class, TestSecurityConfig.class })
@DisplayName("Schema: the migrations build what the entities expect")
class SchemaMatchesEntitiesTest {

    @Autowired
    private DataSource dataSource;

    @Test
    @DisplayName("Hibernate validates every entity against the migrated database, and every change set ran")
    void migratedSchemaValidates() {
        // Getting here means the context started: Liquibase ran and Hibernate validated.
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Integer ran = jdbc.queryForObject("SELECT COUNT(*) FROM databasechangelog", Integer.class);
        assertThat(ran).isPositive();
        Integer settlementTables = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE UPPER(table_name) LIKE 'HAND_SETTLEMENT%'",
                Integer.class);
        assertThat(settlementTables).isEqualTo(6);
    }
}
