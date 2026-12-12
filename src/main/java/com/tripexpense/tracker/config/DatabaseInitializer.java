package com.tripexpense.tracker.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class DatabaseInitializer implements CommandLineRunner {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void run(String... args) {
        try {
            log.info("Checking and verifying database schema columns...");
            jdbcTemplate.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS provider VARCHAR(32) DEFAULT 'LOCAL'");
            jdbcTemplate.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS provider_id VARCHAR(255)");
            jdbcTemplate.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS picture TEXT");
            jdbcTemplate.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS username_configured BOOLEAN DEFAULT TRUE");
            jdbcTemplate.execute("UPDATE users SET provider = 'LOCAL' WHERE provider IS NULL");
            jdbcTemplate.execute("UPDATE users SET username_configured = TRUE WHERE username_configured IS NULL");

            jdbcTemplate.execute("ALTER TABLE trip_groups ADD COLUMN IF NOT EXISTS status VARCHAR(32) DEFAULT 'ACTIVE'");
            jdbcTemplate.execute("UPDATE trip_groups SET status = 'ACTIVE' WHERE status IS NULL");

            jdbcTemplate.execute("ALTER TABLE pre_trip_members ADD COLUMN IF NOT EXISTS split_mode VARCHAR(32) DEFAULT 'FROM_START'");
            jdbcTemplate.execute("ALTER TABLE pre_trip_members ADD COLUMN IF NOT EXISTS effective_from TIMESTAMP");
            jdbcTemplate.execute("ALTER TABLE pre_trip_members ADD COLUMN IF NOT EXISTS effective_to TIMESTAMP");
            jdbcTemplate.execute("ALTER TABLE pre_trip_members ADD COLUMN IF NOT EXISTS is_departed BOOLEAN DEFAULT FALSE");
            jdbcTemplate.execute("ALTER TABLE pre_trip_members ADD COLUMN IF NOT EXISTS settled_on_departure BOOLEAN DEFAULT FALSE");
            jdbcTemplate.execute("ALTER TABLE expenses ADD COLUMN IF NOT EXISTS expense_time TIME");
            jdbcTemplate.execute("UPDATE pre_trip_members SET split_mode = 'FROM_START' WHERE split_mode IS NULL");
            jdbcTemplate.execute("UPDATE pre_trip_members SET is_departed = FALSE WHERE is_departed IS NULL");
            jdbcTemplate.execute("UPDATE pre_trip_members SET settled_on_departure = FALSE WHERE settled_on_departure IS NULL");

            jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS member_expense_allocations (
                    id BIGSERIAL PRIMARY KEY,
                    member_id BIGINT NOT NULL REFERENCES pre_trip_members(id) ON DELETE CASCADE,
                    expense_id BIGINT,
                    source_type VARCHAR(32),
                    title VARCHAR(255) NOT NULL,
                    original_amount NUMERIC(10, 2),
                    allocated_amount NUMERIC(10, 2) NOT NULL,
                    days_count INT,
                    total_days INT,
                    notes TEXT,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
            """);

            // Data hygiene: replace stored user emails with their configured public usernames
            jdbcTemplate.execute("""
                UPDATE trip_group_members tgm
                SET username = u.username
                FROM users u
                WHERE u.username_configured = TRUE
                  AND u.email IS NOT NULL AND u.email <> ''
                  AND LOWER(tgm.username) = LOWER(u.email)
                  AND LOWER(u.username) <> LOWER(u.email)
                  AND NOT EXISTS (
                      SELECT 1 FROM trip_group_members dup
                      WHERE dup.group_id = tgm.group_id
                        AND LOWER(dup.username) = LOWER(u.username)
                  )
            """);

            jdbcTemplate.execute("""
                UPDATE pre_trip_members pm
                SET name = u.username
                FROM users u
                WHERE u.username_configured = TRUE
                  AND u.email IS NOT NULL AND u.email <> ''
                  AND LOWER(pm.name) = LOWER(u.email)
                  AND LOWER(u.username) <> LOWER(u.email)
                  AND NOT EXISTS (
                      SELECT 1 FROM pre_trip_members dup
                      WHERE dup.trip_group_id = pm.trip_group_id
                        AND LOWER(dup.name) = LOWER(u.username)
                  )
            """);

            jdbcTemplate.execute("""
                UPDATE expenses e
                SET paid_by = u.username
                FROM users u
                WHERE u.username_configured = TRUE
                  AND u.email IS NOT NULL AND u.email <> ''
                  AND LOWER(e.paid_by) = LOWER(u.email)
                  AND LOWER(u.username) <> LOWER(u.email)
            """);

            jdbcTemplate.execute("""
                UPDATE pre_trip_expenses pe
                SET spent_by = u.username
                FROM users u
                WHERE u.username_configured = TRUE
                  AND u.email IS NOT NULL AND u.email <> ''
                  AND LOWER(pe.spent_by) = LOWER(u.email)
                  AND LOWER(u.username) <> LOWER(u.email)
            """);

            // Sync missing PreTripMember records for any active group creator or member
            jdbcTemplate.execute("""
                INSERT INTO pre_trip_members (name, budget_limit, split_mode, is_departed, settled_on_departure, trip_group_id)
                SELECT u.username, 10000.00, 'FROM_START', FALSE, FALSE, tg.id
                FROM trip_groups tg
                JOIN users u ON tg.creator_id = u.id
                WHERE NOT EXISTS (
                    SELECT 1 FROM pre_trip_members pm
                    WHERE pm.trip_group_id = tg.id
                      AND LOWER(pm.name) = LOWER(u.username)
                )
            """);

            jdbcTemplate.execute("""
                INSERT INTO pre_trip_members (name, budget_limit, split_mode, is_departed, settled_on_departure, trip_group_id)
                SELECT DISTINCT COALESCE(u.username, TRIM(tgm.username)), 10000.00, 'FROM_START', FALSE, FALSE, tgm.group_id
                FROM trip_group_members tgm
                LEFT JOIN users u ON (u.email IS NOT NULL AND LOWER(u.email) = LOWER(TRIM(tgm.username)))
                                  OR LOWER(u.username) = LOWER(TRIM(tgm.username))
                WHERE tgm.username IS NOT NULL AND TRIM(tgm.username) <> ''
                  AND NOT EXISTS (
                      SELECT 1 FROM pre_trip_members pm
                      WHERE pm.trip_group_id = tgm.group_id
                        AND (LOWER(pm.name) = LOWER(TRIM(tgm.username))
                             OR (u.username IS NOT NULL AND LOWER(pm.name) = LOWER(u.username))
                             OR (u.email IS NOT NULL AND LOWER(pm.name) = LOWER(u.email)))
                  )
            """);

            log.info("Database schema columns and allocation tables verified successfully!");
        } catch (Exception e) {
            log.warn("Auto-migration schema notice: {}", e.getMessage());
        }
    }
}
