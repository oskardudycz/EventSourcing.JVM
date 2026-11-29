package io.eventdriven.core.projections;

import org.hibernate.dialect.PostgreSQLDialect;

/**
 * PostgreSQL for the views, with no check on an enum column's values. Hibernate's schema update adds tables and
 * columns, but never changes a check it created, so a view table that an older version created would refuse a value
 * added to an enum later, and its view would stop.
 */
public class ViewsPostgreSQLDialect extends PostgreSQLDialect {
    @Override
    public String getCheckCondition(String columnName, Class<? extends Enum<?>> enumType) {
        return null;
    }
}
