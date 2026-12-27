package com.example.media.registry;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.example.media.registry.MediaRegistryVerificationCluster.execute;
import static com.example.media.registry.MediaRegistryVerificationCluster.rows;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The JDBC and {@code EXPLAIN} readers both verification suites share: column metadata,
 * {@code SHOW CREATE TABLE}, the uniqueness/FK check lines of an insert plan, and the SQLSTATE
 * assertions.
 */
final class VerificationSql {

    private VerificationSql() {
    }

    static Map<String, String> column(Connection connection, String table, String name)
            throws SQLException {
        return rows(connection, "SHOW COLUMNS FROM " + table).stream()
                .filter(row -> name.equals(row.get("column_name")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no column " + name + " in " + table));
    }

    static List<String> columnNames(Connection connection, String table) throws SQLException {
        return rows(connection, "SHOW COLUMNS FROM " + table).stream()
                .map(row -> row.get("column_name"))
                .toList();
    }

    static String showCreate(Connection connection, String table) throws SQLException {
        return rows(connection, "SHOW CREATE TABLE " + table).getFirst().get("create_statement");
    }

    static List<String> selectedColumnLabels(Connection connection, String sql)
            throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            ResultSetMetaData metaData = resultSet.getMetaData();
            List<String> labels = new ArrayList<>();
            for (int index = 1; index <= metaData.getColumnCount(); index++) {
                labels.add(metaData.getColumnLabel(index).toLowerCase(Locale.ROOT));
            }
            return labels;
        }
    }

    static List<String> explain(Connection connection, String sql) throws SQLException {
        List<String> lines = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("EXPLAIN " + sql)) {
            while (resultSet.next()) {
                lines.add(resultSet.getString(1));
            }
        }
        return lines;
    }

    static List<String> explainInsert(Connection connection, String insertSql)
            throws SQLException {
        return explain(connection, insertSql);
    }

    static List<String> uniquenessChecks(List<String> plan) {
        return planLines(plan, "uniqueness check:");
    }

    static List<String> fkChecks(List<String> plan) {
        return planLines(plan, "FK check:");
    }

    static List<String> planLines(List<String> plan, String needle) {
        return plan.stream()
                .map(line -> line.trim().replaceAll("^\"|\"$", ""))
                .filter(line -> line.contains(needle))
                .toList();
    }

    static SQLException expectSqlState(Connection connection, String sql,
                                       String expectedSqlState, String messageFragment) {
        try {
            execute(connection, sql);
        } catch (SQLException e) {
            assertThat(e.getSQLState())
                    .as("SQLSTATE of: %s (%s)", sql, e.getMessage())
                    .isEqualTo(expectedSqlState);
            if (messageFragment != null) {
                assertThat(e.getMessage())
                        .as("message of: %s", sql)
                        .contains(messageFragment);
            }
            return e;
        }
        throw new AssertionError(
                "expected SQLSTATE " + expectedSqlState + " but the statement succeeded: " + sql);
    }
}
