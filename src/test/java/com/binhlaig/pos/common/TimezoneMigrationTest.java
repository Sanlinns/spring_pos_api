package com.binhlaig.pos.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.sql.*;
import java.nio.file.*;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SESSION_TEST_URL", matches="jdbc:postgresql://.*")
class TimezoneMigrationTest {
    @Test void additiveMigrationPreservesHistoricalValuesAndTypes() throws Exception {
        String url = System.getenv("SESSION_TEST_URL");
        if (!url.matches("jdbc:postgresql://(localhost|127\\.0\\.0\\.1):[0-9]+/session_test"))
            throw new IllegalArgumentException("Disposable session_test database required");
        try (Connection c = DriverManager.getConnection(url, "postgres", "session-test-only")) {
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                String schema = "timezone_" + UUID.randomUUID().toString().replace("-", "");
                s.execute("create schema " + schema);
                s.execute("set local search_path to " + schema);
                s.execute("create table shops(id bigint primary key)");
                s.execute("insert into shops values (1)");
                for (String table : new String[]{"pos_receipts", "tasks", "shop_features", "timecard_schedules", "receipt_settings", "receipt_ads"})
                    s.execute("create table " + table + "(created_at timestamp, updated_at timestamp)");
                s.execute("create table timecard_shifts(clock_in_time timestamp, clock_out_time timestamp)");
                s.execute("create table timecard_breaks(start_time timestamp, end_time timestamp)");
                s.execute("insert into pos_receipts(created_at) values ('2026-10-06 09:00:00')");
                s.execute("set local time zone 'America/Los_Angeles'");
                s.execute(Files.readString(Path.of("src/main/resources/db/migration/V32__shop_timezones_and_utc_events.sql")));
                try (ResultSet r = s.executeQuery("select created_at::text, created_at_utc, pg_typeof(created_at)::text, pg_typeof(created_at_utc)::text from pos_receipts")) {
                    r.next();
                    assertThat(r.getString(1)).isEqualTo("2026-10-06 09:00:00");
                    assertThat(r.getObject(2)).isNull();
                    assertThat(r.getString(3)).isEqualTo("timestamp without time zone");
                    assertThat(r.getString(4)).isEqualTo("timestamp with time zone");
                }
                try (ResultSet r = s.executeQuery("select timezone from shops")) {
                    r.next(); assertThat(r.getString(1)).isEqualTo("Asia/Yangon");
                }
                Savepoint point = c.setSavepoint();
                assertThatThrownBy(() -> s.execute("update shops set timezone='UTC'"))
                        .isInstanceOf(SQLException.class).hasMessageContaining("shops_timezone_supported");
                c.rollback(point);
                c.rollback();
            }
        }
    }
}
