package io.eventdriven.core.projections;

import static org.assertj.core.api.Assertions.assertThat;

import io.eventdriven.testing.projections.ProjectionsDatabase;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

public class ViewTablesTests {
    private final ProjectionsDatabase database = ProjectionsDatabase.POSTGRESQL;

    @Test
    public void noViewTableLimitsAColumnToTheValuesOfTheVersionThatCreatedIt() {
        var viewTables = database.bean(EntityManagerFactory.class).getMetamodel().getEntities().stream()
                .map(entity -> entity.getJavaType().getSimpleName())
                .map(ViewTablesTests::tableNameOf)
                .toList();

        var checks = database.bean(JdbcTemplate.class)
                .queryForList("""
                        select conrelid::regclass::text || ': ' || pg_get_constraintdef(oid)
                        from pg_constraint
                        where contype = 'c' and conrelid::regclass::text = any (?)
                        """, String.class, (Object) viewTables.toArray(String[]::new));

        assertThat(viewTables).contains("order_status", "customer_order", "customer_shopping_cart");
        assertThat(checks).isEmpty();
    }

    private static String tableNameOf(String entityName) {
        return entityName.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase();
    }
}
