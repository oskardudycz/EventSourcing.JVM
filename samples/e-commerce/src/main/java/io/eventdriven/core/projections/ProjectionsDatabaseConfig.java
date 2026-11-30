package io.eventdriven.core.projections;

import io.eventdriven.core.configuration.Settings;
import io.eventdriven.core.subscriptions.SubscriptionCheckpoint;
import io.eventdriven.core.subscriptions.SubscriptionCheckpointRepository;
import io.eventdriven.core.subscriptions.SubscriptionCheckpoints;
import io.eventdriven.core.subscriptions.SubscriptionDeadLetterRepository;
import javax.sql.DataSource;
import org.hibernate.cfg.AvailableSettings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
@AutoConfigurationPackage(basePackageClasses = SubscriptionCheckpoint.class)
public class ProjectionsDatabaseConfig {
    @Bean
    @ConfigurationProperties("spring.datasource.hikari")
    DataSource dataSource(@Value("${projections.database}") String type, DataSourceProperties properties) {
        return switch (type) {
            case "h2" ->
                new EmbeddedDatabaseBuilder()
                        .setType(EmbeddedDatabaseType.H2)
                        .generateUniqueName(true)
                        .build();
            case "postgresql" -> properties.initializeDataSourceBuilder().build();
            default -> throw Settings.unknownValue("projections.database", type, "h2", "postgresql");
        };
    }

    @Bean
    HibernatePropertiesCustomizer viewsDialect(@Value("${projections.database}") String type) {
        return properties -> {
            if (type.equals("postgresql"))
                properties.put(AvailableSettings.DIALECT, ViewsPostgreSQLDialect.class.getName());
        };
    }

    @Bean
    SubscriptionCheckpoints subscriptionCheckpoints(
            SubscriptionCheckpointRepository repository,
            SubscriptionDeadLetterRepository deadLetters,
            PlatformTransactionManager transactionManager) {
        return new SubscriptionCheckpoints(repository, deadLetters, transactionManager);
    }
}
