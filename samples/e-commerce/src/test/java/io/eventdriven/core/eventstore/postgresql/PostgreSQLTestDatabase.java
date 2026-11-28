package io.eventdriven.core.eventstore.postgresql;

import com.zaxxer.hikari.HikariDataSource;
import io.eventdriven.testing.TestDatabases;

public final class PostgreSQLTestDatabase {
    private PostgreSQLTestDatabase() {}

    public static HikariDataSource dataSource() {
        var postgreSQL = TestDatabases.newPostgreSQLDatabase();
        var dataSource = new HikariDataSource();
        dataSource.setJdbcUrl(postgreSQL.url());
        dataSource.setUsername(postgreSQL.username());
        dataSource.setPassword(postgreSQL.password());

        return dataSource;
    }
}
