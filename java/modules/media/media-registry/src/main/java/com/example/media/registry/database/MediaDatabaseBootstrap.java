package com.example.media.registry.database;

import liquibase.integration.spring.SpringLiquibase;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.beans.factory.config.BeanPostProcessor;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * Bootstraps the multi-region media database before Liquibase runs its migrations: creates the
 * configured primary region and the region list on the current database, sets the survival goal,
 * and asserts that the connection's gateway region is the deployment's {@code media.region}.
 *
 * <p>It is a {@link BeanPostProcessor} so it runs when the {@link SpringLiquibase} bean is about
 * to be initialized, before its {@code afterPropertiesSet} applies the changelog. The bootstrap is
 * idempotent: repeated startups (including the other regional deployments) validate the existing
 * regions and only add missing configured regions.</p>
 */
@Slf4j
@NullMarked
public final class MediaDatabaseBootstrap implements BeanPostProcessor {
    private final MediaRegionProperties properties;
    private final AtomicBoolean applied = new AtomicBoolean();

    public MediaDatabaseBootstrap(MediaRegionProperties properties) {
        this.properties = properties;
    }

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) {
        if (bean instanceof SpringLiquibase liquibase && applied.compareAndSet(false, true))
            apply(liquibase.getDataSource());
        return bean;
    }

    private void apply(DataSource dataSource) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(true);
            var database = queryString(connection, "SELECT current_database()");
            bootstrapRegions(connection, database);
            assertGatewayRegion(connection);
            log.info("Media database '{}' bootstrapped for region '{}': primary='{}', regions={}",
                    database, properties.region(), properties.database().primaryRegion(),
                    properties.database().regions());
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "could not bootstrap the multi-region media database: " + e.getMessage(), e);
        }
    }

    private void bootstrapRegions(Connection connection, String database) throws SQLException {
        var desiredPrimary = properties.database().primaryRegion();
        var existing = regions(connection, database);
        if (existing.isEmpty()) {
            execute(connection, "ALTER DATABASE " + quoteIdentifier(database)
                    + " SET PRIMARY REGION " + quoteString(desiredPrimary));
            for (var region : properties.database().regions()) {
                if (!region.equals(desiredPrimary))
                    addRegion(connection, database, region);
            }
        } else {
            var currentPrimary = existing.stream()
                    .filter(Region::primary)
                    .map(Region::name)
                    .findFirst()
                    .orElse(null);
            if (!desiredPrimary.equals(currentPrimary))
                throw new IllegalStateException("media.database.primary-region '" + desiredPrimary
                        + "' does not match the database primary region '" + currentPrimary + "'");
            Set<String> existingNames = existing.stream()
                    .map(Region::name)
                    .collect(Collectors.toSet());
            for (var region : properties.database().regions()) {
                if (!existingNames.contains(region))
                    addRegion(connection, database, region);
            }
        }
        execute(connection, "ALTER DATABASE " + quoteIdentifier(database) + " SURVIVE ZONE FAILURE");
    }

    private void addRegion(Connection connection, String database, String region) throws SQLException {
        try {
            execute(connection, "ALTER DATABASE " + quoteIdentifier(database)
                    + " ADD REGION " + quoteString(region));
        } catch (SQLException e) {
            // Another deployment starting at the same time may have added the region already.
            if (regions(connection, database).stream().noneMatch(existing -> existing.name().equals(region)))
                throw e;
            log.debug("Region '{}' was already added to database '{}'", region, database);
        }
    }

    private void assertGatewayRegion(Connection connection) throws SQLException {
        var gateway = queryString(connection, "SELECT gateway_region()");
        if (!properties.region().equals(gateway))
            throw new IllegalStateException("the configured media.region '" + properties.region()
                    + "' does not match gateway_region() '" + gateway
                    + "'; connect the datasource to a CockroachDB node in the configured region");
    }

    private List<Region> regions(Connection connection, String database) throws SQLException {
        List<Region> regions = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(
                     "SHOW REGIONS FROM DATABASE " + quoteIdentifier(database))) {
            while (resultSet.next()) {
                regions.add(new Region(
                        resultSet.getString("region"),
                        "t".equals(resultSet.getString("primary"))));
            }
        }
        return regions;
    }

    private static String queryString(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            if (!resultSet.next())
                throw new SQLException("no row returned by: " + sql);
            return resultSet.getString(1);
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    private static String quoteString(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    private record Region(String name, boolean primary) {
    }
}
