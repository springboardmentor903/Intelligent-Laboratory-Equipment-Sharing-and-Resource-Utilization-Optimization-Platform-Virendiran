package com.labresource.platform.auth;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

@Component
public class PostgresDatabase {
    private static final Logger log = LoggerFactory.getLogger(PostgresDatabase.class);
    private final String url;
    private final HikariDataSource dataSource;

    public PostgresDatabase(@Value("${spring.datasource.url}") String url,
                            @Value("${spring.datasource.username}") String username,
                            @Value("${spring.datasource.password}") String password) {
        String jdbcUrl = normalizeJdbcUrl(url);
        this.url = jdbcUrl;
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl);
        config.setUsername(username);
        config.setPassword(password);
        config.setPoolName("lab-resource-postgres");
        config.setMaximumPoolSize(10);
        config.setMinimumIdle(2);
        config.setConnectionTimeout(5_000);
        config.setValidationTimeout(3_000);
        config.setConnectionInitSql("SET statement_timeout = '8s'");
        config.addDataSourceProperty("connectTimeout", 5);
        config.addDataSourceProperty("socketTimeout", 15);
        this.dataSource = new HikariDataSource(config);
    }

    /** Render supplies PostgreSQL URLs as postgres:// or postgresql:// URIs. */
    private static String normalizeJdbcUrl(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("DB_URL is required.");
        if (value.startsWith("jdbc:postgresql:")) return value;
        if (!value.startsWith("postgres://") && !value.startsWith("postgresql://")) return value;
        try {
            URI uri = URI.create(value);
            if (uri.getHost() == null || uri.getRawPath() == null || uri.getRawPath().equals("/")) {
                throw new IllegalArgumentException("DB_URL must include a PostgreSQL host and database name.");
            }
            String host = uri.getHost();
            String port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
            String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
            // Credentials are supplied separately with DB_USER and DB_PASSWORD. Never log them from the URL.
            return "jdbc:postgresql://" + host + port + uri.getRawPath() + query;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("DB_URL must be a valid PostgreSQL JDBC URL or connection URI.", e);
        }
    }

    @PostConstruct
    void initialize() {
        try {
            Class.forName("org.postgresql.Driver");
            try (Connection connection = open(); Statement statement = connection.createStatement()) {
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS institutions (
                      id BIGSERIAL PRIMARY KEY,
                      name VARCHAR(160) NOT NULL UNIQUE,
                      created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
                    )
                    """);
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS users (
                      id BIGSERIAL PRIMARY KEY,
                      name VARCHAR(80) NOT NULL,
                      email VARCHAR(254) NOT NULL UNIQUE,
                      password_hash TEXT NOT NULL,
                      password_salt TEXT NOT NULL,
                      is_approved BOOLEAN NOT NULL DEFAULT FALSE,
                      created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                      institution_id BIGINT REFERENCES institutions(id),
                      role VARCHAR(40) NOT NULL DEFAULT 'RESEARCHER_STUDENT'
                    )
                    """);
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS instruments (
                      id BIGSERIAL PRIMARY KEY,
                      name VARCHAR(120) NOT NULL,
                      category VARCHAR(80) NOT NULL,
                      location VARCHAR(120) NOT NULL,
                      status VARCHAR(30) NOT NULL,
                      description TEXT NOT NULL,
                      asset_tag VARCHAR(80),
                      owner_institution_id BIGINT REFERENCES institutions(id),
                      is_shareable BOOLEAN NOT NULL DEFAULT FALSE
                    )
                    """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_users_pending ON users (is_approved, created_at)");
                statement.execute("INSERT INTO institutions(name) VALUES ('Local Research Institution') ON CONFLICT (name) DO NOTHING");
                statement.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS institution_id BIGINT REFERENCES institutions(id)");
                statement.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS role VARCHAR(40) NOT NULL DEFAULT 'RESEARCHER'");
                statement.execute("ALTER TABLE users ALTER COLUMN role SET DEFAULT 'RESEARCHER_STUDENT'");
                statement.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS is_active BOOLEAN NOT NULL DEFAULT TRUE");
                statement.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS approval_rejection_reason TEXT");
                statement.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS approval_reviewed_at TIMESTAMPTZ");
                statement.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS approval_reviewed_by BIGINT REFERENCES users(id)");
                statement.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS phone VARCHAR(40)");
                statement.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS department_id BIGINT");
                statement.execute("UPDATE users SET role='RESEARCHER_STUDENT' WHERE role IN ('RESEARCHER','STUDENT')");
                statement.execute("CREATE TABLE IF NOT EXISTS departments (id BIGSERIAL PRIMARY KEY, institution_id BIGINT NOT NULL REFERENCES institutions(id), name VARCHAR(120) NOT NULL, code VARCHAR(40) NOT NULL, is_active BOOLEAN NOT NULL DEFAULT TRUE, head_user_id BIGINT REFERENCES users(id), created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP, UNIQUE(institution_id,code))");
                statement.execute("CREATE TABLE IF NOT EXISTS department_head_requests (id BIGSERIAL PRIMARY KEY, user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE, department_id BIGINT NOT NULL REFERENCES departments(id) ON DELETE CASCADE, institution_id BIGINT NOT NULL REFERENCES institutions(id), status VARCHAR(20) NOT NULL DEFAULT 'PENDING', reviewed_by BIGINT REFERENCES users(id), reviewed_at TIMESTAMPTZ, decision_reason VARCHAR(1000), created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
                statement.execute("DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname='fk_users_department') THEN ALTER TABLE users ADD CONSTRAINT fk_users_department FOREIGN KEY (department_id) REFERENCES departments(id); END IF; END $$");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS department_id BIGINT REFERENCES departments(id)");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS requires_approval BOOLEAN NOT NULL DEFAULT FALSE");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS operating_hours_configured BOOLEAN NOT NULL DEFAULT FALSE");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS utilization_target_percent NUMERIC(5,2)");
                statement.execute("CREATE TABLE IF NOT EXISTS instrument_operating_hours (instrument_id BIGINT NOT NULL REFERENCES instruments(id) ON DELETE CASCADE, day_of_week SMALLINT NOT NULL CHECK (day_of_week BETWEEN 1 AND 7), opens_at TIME NOT NULL, closes_at TIME NOT NULL, PRIMARY KEY(instrument_id,day_of_week), CHECK (closes_at>opens_at))");
                statement.execute("CREATE TABLE IF NOT EXISTS utilization_snapshots (instrument_id BIGINT NOT NULL REFERENCES instruments(id) ON DELETE CASCADE, snapshot_date DATE NOT NULL, used_minutes NUMERIC(12,2) NOT NULL DEFAULT 0, available_minutes NUMERIC(12,2) NOT NULL DEFAULT 0, utilization_percent NUMERIC(7,3), created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY(instrument_id,snapshot_date))");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_operating_hours_instrument ON instrument_operating_hours(instrument_id,day_of_week)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_utilization_snapshots_date ON utilization_snapshots(snapshot_date,instrument_id)");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS manufacturer VARCHAR(120)");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS model VARCHAR(120)");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS serial_number VARCHAR(120)");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS hourly_cost NUMERIC(12,2) NOT NULL DEFAULT 0");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS purchase_date DATE");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS purchase_cost NUMERIC(14,2)");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS specifications TEXT");
                statement.execute("CREATE TABLE IF NOT EXISTS instrument_tags (instrument_id BIGINT NOT NULL REFERENCES instruments(id) ON DELETE CASCADE, tag VARCHAR(60) NOT NULL, PRIMARY KEY(instrument_id,tag))");
                statement.execute("CREATE TABLE IF NOT EXISTS instrument_documents (id BIGSERIAL PRIMARY KEY, instrument_id BIGINT NOT NULL REFERENCES instruments(id) ON DELETE CASCADE, title VARCHAR(160) NOT NULL, url VARCHAR(1000) NOT NULL, document_type VARCHAR(40) NOT NULL DEFAULT 'OTHER', created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
                statement.execute("CREATE TABLE IF NOT EXISTS calibration_records (id BIGSERIAL PRIMARY KEY, instrument_id BIGINT NOT NULL REFERENCES instruments(id) ON DELETE CASCADE, calibrated_at DATE NOT NULL, due_date DATE NOT NULL, performed_by VARCHAR(120), notes VARCHAR(1000), created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
                statement.execute("CREATE TABLE IF NOT EXISTS equipment_waitlist (id BIGSERIAL PRIMARY KEY, instrument_id BIGINT NOT NULL REFERENCES instruments(id), user_id BIGINT NOT NULL REFERENCES users(id), requested_start TIMESTAMPTZ, requested_end TIMESTAMPTZ, status VARCHAR(20) NOT NULL DEFAULT 'WAITING', created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP, notification_at TIMESTAMPTZ, offer_expires_at TIMESTAMPTZ)");
                statement.execute("ALTER TABLE equipment_waitlist ADD COLUMN IF NOT EXISTS notification_at TIMESTAMPTZ");
                statement.execute("ALTER TABLE equipment_waitlist ADD COLUMN IF NOT EXISTS offer_expires_at TIMESTAMPTZ");
                statement.execute("ALTER TABLE equipment_waitlist DROP CONSTRAINT IF EXISTS equipment_waitlist_instrument_id_user_id_status_key");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_waitlist_fifo ON equipment_waitlist(instrument_id,status,created_at,id)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_waitlist_request_window ON equipment_waitlist(instrument_id,requested_start,requested_end,status)");
                statement.execute("CREATE TABLE IF NOT EXISTS booking_series (recurrence_id VARCHAR(36) PRIMARY KEY, user_id BIGINT NOT NULL REFERENCES users(id), instrument_id BIGINT NOT NULL REFERENCES instruments(id), frequency VARCHAR(10) NOT NULL CHECK (frequency IN ('DAILY','WEEKLY')), recurrence_interval INTEGER NOT NULL CHECK (recurrence_interval > 0), weekdays SMALLINT[] NOT NULL DEFAULT '{}', until_date DATE NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS asset_tag VARCHAR(80)");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS owner_institution_id BIGINT REFERENCES institutions(id)");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS is_shareable BOOLEAN NOT NULL DEFAULT FALSE");
                statement.execute("ALTER TABLE instruments DROP CONSTRAINT IF EXISTS instruments_name_key");
                statement.execute("UPDATE instruments SET asset_tag = 'LAB-' || LPAD(id::text, 5, '0') WHERE asset_tag IS NULL");
                statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_instruments_asset_tag ON instruments (asset_tag) WHERE asset_tag IS NOT NULL");
                statement.execute("UPDATE instruments SET owner_institution_id=(SELECT id FROM institutions WHERE name='Local Research Institution') WHERE owner_institution_id IS NULL");
                statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_instruments_owner_name ON instruments(owner_institution_id,LOWER(name)) WHERE owner_institution_id IS NOT NULL");
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS sharing_listings (
                      id BIGSERIAL PRIMARY KEY,
                      equipment_id BIGINT NOT NULL UNIQUE REFERENCES instruments(id) ON DELETE CASCADE,
                      fee_per_hour NUMERIC(12,2) NOT NULL CHECK (fee_per_hour >= 0),
                      external_share_percentage NUMERIC(5,2) NOT NULL CHECK (external_share_percentage >= 0 AND external_share_percentage <= 100),
                      minimum_notice_hours INTEGER NOT NULL CHECK (minimum_notice_hours >= 0),
                      maximum_booking_hours INTEGER NOT NULL CHECK (maximum_booking_hours > 0),
                      sharing_terms VARCHAR(2000) NOT NULL,
                      is_active BOOLEAN NOT NULL DEFAULT TRUE,
                      created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                      updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
                    )
                    """);
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS sharing_requests (
                      id BIGSERIAL PRIMARY KEY,
                      equipment_id BIGINT NOT NULL REFERENCES instruments(id),
                      requester_id BIGINT NOT NULL REFERENCES users(id),
                      requester_institution_id BIGINT NOT NULL REFERENCES institutions(id),
                      purpose VARCHAR(500) NOT NULL CHECK (length(trim(purpose)) > 0),
                      start_date DATE NOT NULL,
                      end_date DATE NOT NULL,
                      status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','FORWARDED','APPROVED','REJECTED','WITHDRAWN')),
                      requester_reviewed_by BIGINT REFERENCES users(id),
                      requester_reviewed_at TIMESTAMPTZ,
                      requester_review_remarks VARCHAR(1000),
                      reviewed_by BIGINT REFERENCES users(id),
                      reviewed_at TIMESTAMPTZ,
                      review_remarks VARCHAR(1000),
                      created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                      CHECK (end_date >= start_date)
                    )
                    """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_sharing_requests_requester ON sharing_requests(requester_id, created_at DESC)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_sharing_requests_route ON sharing_requests(requester_institution_id, status, created_at DESC)");
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS sharing_agreements (
                      id BIGSERIAL PRIMARY KEY,
                      request_id BIGINT NOT NULL UNIQUE REFERENCES sharing_requests(id),
                      equipment_id BIGINT NOT NULL REFERENCES instruments(id),
                      owner_institution_id BIGINT NOT NULL REFERENCES institutions(id),
                      partner_institution_id BIGINT NOT NULL REFERENCES institutions(id),
                      start_date DATE NOT NULL,
                      end_date DATE NOT NULL,
                      allowed_start TIME,
                      allowed_end TIME,
                      fee_per_hour NUMERIC(12,2) NOT NULL CHECK (fee_per_hour >= 0),
                      status VARCHAR(12) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','REVOKED')),
                      approved_by BIGINT NOT NULL REFERENCES users(id),
                      approved_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                      revoked_by BIGINT REFERENCES users(id),
                      revoked_at TIMESTAMPTZ,
                      revocation_reason VARCHAR(1000),
                      CHECK (end_date >= start_date),
                      CHECK ((allowed_start IS NULL AND allowed_end IS NULL) OR (allowed_start IS NOT NULL AND allowed_end IS NOT NULL AND allowed_end > allowed_start))
                    )
                    """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_sharing_agreements_owner ON sharing_agreements(owner_institution_id, status, end_date)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_sharing_agreements_partner ON sharing_agreements(partner_institution_id, status, end_date)");
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS access_grants (
                      id BIGSERIAL PRIMARY KEY,
                      agreement_id BIGINT NOT NULL REFERENCES sharing_agreements(id),
                      user_id BIGINT NOT NULL REFERENCES users(id),
                      granted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                      revoked_by BIGINT REFERENCES users(id),
                      revoked_at TIMESTAMPTZ,
                      revocation_reason VARCHAR(1000),
                      UNIQUE(agreement_id,user_id)
                    )
                    """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_access_grants_user ON access_grants(user_id, agreement_id, revoked_at)");
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS bookings (
                      id BIGSERIAL PRIMARY KEY,
                      instrument_id BIGINT NOT NULL REFERENCES instruments(id),
                      agreement_id BIGINT REFERENCES sharing_agreements(id),
                      user_id BIGINT NOT NULL REFERENCES users(id),
                      start_time TIMESTAMPTZ NOT NULL,
                      end_time TIMESTAMPTZ NOT NULL,
                      purpose VARCHAR(1000) NOT NULL,
                      status VARCHAR(30) NOT NULL,
                      approved_by BIGINT REFERENCES users(id),
                      approved_at TIMESTAMPTZ,
                      rejection_reason VARCHAR(1000),
                      cancelled_at TIMESTAMPTZ,
                      cancellation_reason VARCHAR(1000),
                      created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                      CHECK (end_time > start_time)
                    )
                    """);
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS booking_history (
                      id BIGSERIAL PRIMARY KEY,
                      booking_id BIGINT NOT NULL REFERENCES bookings(id) ON DELETE CASCADE,
                      previous_status VARCHAR(30),
                      new_status VARCHAR(30) NOT NULL,
                      changed_by BIGINT REFERENCES users(id),
                      changed_by_name VARCHAR(254) NOT NULL,
                      changed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                      remarks VARCHAR(1000)
                    )
                    """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_bookings_conflict ON bookings (instrument_id, start_time, end_time) WHERE status IN ('PENDING_APPROVAL','CONFIRMED','IN_USE')");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_bookings_user ON bookings (user_id, start_time DESC)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_booking_history ON booking_history (booking_id, changed_at)");
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS booking_holds (
                      id BIGSERIAL PRIMARY KEY,
                      instrument_id BIGINT NOT NULL REFERENCES instruments(id),
                      user_id BIGINT NOT NULL REFERENCES users(id),
                      agreement_id BIGINT REFERENCES sharing_agreements(id),
                      start_time TIMESTAMPTZ NOT NULL,
                      end_time TIMESTAMPTZ NOT NULL,
                      expires_at TIMESTAMPTZ NOT NULL,
                      CHECK (end_time > start_time)
                    )
                    """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_booking_holds_active ON booking_holds(instrument_id,start_time,end_time,expires_at)");
                statement.execute("ALTER TABLE bookings ADD COLUMN IF NOT EXISTS approved_by_name VARCHAR(254)");
                statement.execute("ALTER TABLE bookings ADD COLUMN IF NOT EXISTS checked_in_at TIMESTAMPTZ");
                statement.execute("ALTER TABLE bookings ADD COLUMN IF NOT EXISTS checked_out_at TIMESTAMPTZ");
                statement.execute("ALTER TABLE bookings ADD COLUMN IF NOT EXISTS recurrence_id VARCHAR(36) REFERENCES booking_series(recurrence_id)");
                int requeuedBookings=statement.executeUpdate("WITH requeued AS (UPDATE bookings SET status='PENDING_APPROVAL' WHERE status='CONFIRMED' AND approved_by IS NULL AND start_time>CURRENT_TIMESTAMP RETURNING id) INSERT INTO booking_history(booking_id,previous_status,new_status,changed_by_name,remarks) SELECT id,'CONFIRMED','PENDING_APPROVAL','System','Booking approval required; this future booking had not been approved.' FROM requeued");
                if(requeuedBookings>0)log.info("BOOKINGS_REQUEUED_FOR_APPROVAL count={}",requeuedBookings);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_bookings_recurrence ON bookings(recurrence_id,start_time) WHERE recurrence_id IS NOT NULL");
                statement.execute("ALTER TABLE instruments ADD COLUMN IF NOT EXISTS asset_tag VARCHAR(80)");
                statement.execute("ALTER TABLE bookings ADD COLUMN IF NOT EXISTS agreement_id BIGINT REFERENCES sharing_agreements(id)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_bookings_agreement_start ON bookings (agreement_id, start_time) WHERE agreement_id IS NOT NULL");
                statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_instruments_asset_tag ON instruments (asset_tag) WHERE asset_tag IS NOT NULL");
                statement.execute("UPDATE instruments SET asset_tag = 'LAB-' || LPAD(id::text, 5, '0') WHERE asset_tag IS NULL");
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS usage_logs (
                      id BIGSERIAL PRIMARY KEY,
                      instrument_id BIGINT NOT NULL REFERENCES instruments(id),
                      user_id BIGINT NOT NULL REFERENCES users(id),
                      booking_id BIGINT NOT NULL REFERENCES bookings(id),
                      actual_start_time TIMESTAMPTZ NOT NULL,
                      actual_end_time TIMESTAMPTZ,
                      usage_type VARCHAR(40) NOT NULL DEFAULT 'BOOKING',
                      remarks VARCHAR(1000),
                      created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                      CHECK (actual_end_time IS NULL OR actual_end_time >= actual_start_time)
                    )
                    """);
                statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_usage_logs_open_booking ON usage_logs (booking_id) WHERE actual_end_time IS NULL");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_usage_logs_open_equipment ON usage_logs (instrument_id, actual_start_time) WHERE actual_end_time IS NULL");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_usage_logs_booking_actual ON usage_logs (booking_id, actual_start_time, actual_end_time)");
                statement.execute("CREATE TABLE IF NOT EXISTS usage_charges(id BIGSERIAL PRIMARY KEY,booking_id BIGINT NOT NULL UNIQUE REFERENCES bookings(id),equipment_id BIGINT NOT NULL REFERENCES instruments(id),user_id BIGINT NOT NULL REFERENCES users(id),owner_institution_id BIGINT REFERENCES institutions(id),user_institution_id BIGINT REFERENCES institutions(id),department_id BIGINT REFERENCES departments(id),charge_type VARCHAR(16) NOT NULL CHECK(charge_type IN ('INTERNAL','EXTERNAL','UNASSIGNED')),actual_minutes BIGINT NOT NULL CHECK(actual_minutes>0),hourly_rate_snapshot NUMERIC(12,2) NOT NULL,amount NUMERIC(12,2) NOT NULL,period_end DATE NOT NULL,status VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','INVOICED','PAID','CANCELLED')),invoice_id BIGINT,created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_usage_charges_owner_date ON usage_charges(owner_institution_id,period_end)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_usage_charges_user_date ON usage_charges(user_id,period_end)");
                statement.execute("CREATE TABLE IF NOT EXISTS department_budgets(id BIGSERIAL PRIMARY KEY,institution_id BIGINT NOT NULL REFERENCES institutions(id),department_id BIGINT NOT NULL REFERENCES departments(id),fiscal_year INTEGER NOT NULL,budget_amount NUMERIC(14,2) NOT NULL CHECK(budget_amount>=0),created_by BIGINT REFERENCES users(id),updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,UNIQUE(department_id,fiscal_year))");
                statement.execute("CREATE SEQUENCE IF NOT EXISTS invoice_number_seq START WITH 1");
                statement.execute("CREATE TABLE IF NOT EXISTS invoices(id BIGSERIAL PRIMARY KEY,invoice_number VARCHAR(24) NOT NULL UNIQUE,invoice_type VARCHAR(20) NOT NULL CHECK(invoice_type IN ('INTER_INSTITUTION','DEPARTMENT_CHARGEBACK')),sender_institution_id BIGINT NOT NULL REFERENCES institutions(id),recipient_institution_id BIGINT REFERENCES institutions(id),department_id BIGINT REFERENCES departments(id),period_start DATE NOT NULL,period_end DATE NOT NULL,status VARCHAR(16) NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','ISSUED','PAID','CANCELLED')),subtotal NUMERIC(14,2) NOT NULL,tax_rate NUMERIC(6,3) NOT NULL DEFAULT 0,tax_amount NUMERIC(14,2) NOT NULL DEFAULT 0,total_amount NUMERIC(14,2) NOT NULL,due_date DATE,issued_at TIMESTAMPTZ,paid_at TIMESTAMPTZ,created_by BIGINT REFERENCES users(id),created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,CHECK(period_end>=period_start))");
                statement.execute("DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname='fk_usage_charges_invoice') THEN ALTER TABLE usage_charges ADD CONSTRAINT fk_usage_charges_invoice FOREIGN KEY(invoice_id) REFERENCES invoices(id); END IF; END $$");
                statement.execute("UPDATE instruments SET status='AVAILABLE' WHERE LOWER(status)='available'");
                statement.execute("UPDATE instruments SET status='UNDER_MAINTENANCE' WHERE LOWER(status) IN ('maintenance','under maintenance','under_maintenance')");
                statement.execute("UPDATE instruments SET status='OUT_OF_SERVICE' WHERE LOWER(status) IN ('out of service','out_of_service')");
                statement.execute("UPDATE instruments SET status='RETIRED' WHERE LOWER(status)='retired'");
                statement.execute("UPDATE instruments SET status='AVAILABLE' WHERE LOWER(status)='in use' AND NOT EXISTS (SELECT 1 FROM usage_logs ul WHERE ul.instrument_id=instruments.id AND ul.actual_end_time IS NULL)");
                statement.execute("CREATE SEQUENCE IF NOT EXISTS maintenance_work_order_number_seq START WITH 1");
                statement.execute("CREATE TABLE IF NOT EXISTS maintenance_requests (id BIGSERIAL PRIMARY KEY,equipment_id BIGINT NOT NULL REFERENCES instruments(id),requested_by BIGINT NOT NULL REFERENCES users(id),title VARCHAR(160) NOT NULL,description TEXT NOT NULL,priority VARCHAR(20) NOT NULL CHECK(priority IN ('LOW','MEDIUM','HIGH','URGENT')),status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','APPROVED','REJECTED')),reviewed_by BIGINT REFERENCES users(id),reviewed_at TIMESTAMPTZ,review_remarks VARCHAR(1000),work_order_id BIGINT,created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_maintenance_requests_equipment_status ON maintenance_requests(equipment_id,status,created_at DESC)");
                statement.execute("CREATE TABLE IF NOT EXISTS maintenance_schedules (id BIGSERIAL PRIMARY KEY,equipment_id BIGINT NOT NULL REFERENCES instruments(id),title VARCHAR(160) NOT NULL,description TEXT NOT NULL DEFAULT '',repeat_days INTEGER NOT NULL CHECK(repeat_days BETWEEN 1 AND 3650),last_completed_date DATE,next_due_date DATE NOT NULL,is_active BOOLEAN NOT NULL DEFAULT TRUE,created_by BIGINT REFERENCES users(id),created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_maintenance_schedules_due ON maintenance_schedules(is_active,next_due_date)");
                statement.execute("CREATE TABLE IF NOT EXISTS maintenance_work_orders (id BIGSERIAL PRIMARY KEY,work_order_number VARCHAR(24) NOT NULL UNIQUE,equipment_id BIGINT NOT NULL REFERENCES instruments(id),request_id BIGINT REFERENCES maintenance_requests(id),schedule_id BIGINT REFERENCES maintenance_schedules(id),type VARCHAR(20) NOT NULL CHECK(type IN ('PREVENTIVE','CORRECTIVE')),title VARCHAR(160) NOT NULL,description TEXT NOT NULL DEFAULT '',priority VARCHAR(20) NOT NULL CHECK(priority IN ('LOW','MEDIUM','HIGH','URGENT')),scheduled_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,assigned_to BIGINT REFERENCES users(id),status VARCHAR(20) NOT NULL DEFAULT 'OPEN' CHECK(status IN ('OPEN','ASSIGNED','IN_PROGRESS','COMPLETED','CANCELLED')),expected_end_at TIMESTAMPTZ,started_at TIMESTAMPTZ,completed_at TIMESTAMPTZ,cancelled_at TIMESTAMPTZ,resolution_notes VARCHAR(2000),cost NUMERIC(12,2),created_by BIGINT REFERENCES users(id),created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
                statement.execute("ALTER TABLE maintenance_work_orders ADD COLUMN IF NOT EXISTS scheduled_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP");
                statement.execute("ALTER TABLE maintenance_requests ADD COLUMN IF NOT EXISTS work_order_id BIGINT");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_maintenance_work_orders_equipment_status ON maintenance_work_orders(equipment_id,status,created_at DESC)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_maintenance_work_orders_assignee ON maintenance_work_orders(assigned_to,status)");
                statement.execute("ALTER TABLE maintenance_work_orders DROP CONSTRAINT IF EXISTS maintenance_work_orders_type_check");
                statement.execute("ALTER TABLE maintenance_work_orders ADD CONSTRAINT maintenance_work_orders_type_check CHECK(type IN ('PREVENTIVE','CORRECTIVE','CALIBRATION'))");
                statement.execute("CREATE TABLE IF NOT EXISTS maintenance_service_logs (id BIGSERIAL PRIMARY KEY,work_order_id BIGINT NOT NULL REFERENCES maintenance_work_orders(id) ON DELETE CASCADE,actor_id BIGINT REFERENCES users(id),actor_name VARCHAR(254) NOT NULL,previous_status VARCHAR(20),new_status VARCHAR(20),note VARCHAR(2000) NOT NULL DEFAULT '',created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_maintenance_service_logs_order ON maintenance_service_logs(work_order_id,created_at)");
                statement.execute("CREATE TABLE IF NOT EXISTS equipment_downtime (id BIGSERIAL PRIMARY KEY,equipment_id BIGINT NOT NULL REFERENCES instruments(id),work_order_id BIGINT NOT NULL REFERENCES maintenance_work_orders(id),started_at TIMESTAMPTZ NOT NULL,expected_end_at TIMESTAMPTZ,end_at TIMESTAMPTZ,recorded_by BIGINT REFERENCES users(id))");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_calibration_records_equipment_latest ON calibration_records(instrument_id,calibrated_at DESC,due_date DESC)");
                statement.execute("CREATE TABLE IF NOT EXISTS maintenance_files (id BIGSERIAL PRIMARY KEY,equipment_id BIGINT NOT NULL REFERENCES instruments(id) ON DELETE CASCADE,work_order_id BIGINT REFERENCES maintenance_work_orders(id) ON DELETE CASCADE,category VARCHAR(40) NOT NULL CHECK(category IN ('CALIBRATION_CERTIFICATE','EQUIPMENT_DOCUMENT','MAINTENANCE_REPORT')),object_key VARCHAR(1024) NOT NULL UNIQUE,original_filename VARCHAR(255) NOT NULL,content_type VARCHAR(100) NOT NULL,file_size BIGINT NOT NULL,uploaded_by BIGINT REFERENCES users(id),is_active BOOLEAN NOT NULL DEFAULT TRUE,created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
                statement.execute("ALTER TABLE maintenance_files ADD COLUMN IF NOT EXISTS is_active BOOLEAN NOT NULL DEFAULT TRUE");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_maintenance_files_equipment ON maintenance_files(equipment_id,category,created_at DESC)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_maintenance_files_work_order ON maintenance_files(work_order_id,category,created_at DESC)");
                statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_equipment_downtime_active ON equipment_downtime(work_order_id) WHERE end_at IS NULL");
                statement.execute("CREATE TABLE IF NOT EXISTS notifications(id BIGSERIAL PRIMARY KEY,user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,type VARCHAR(60) NOT NULL,title VARCHAR(200) NOT NULL,message TEXT NOT NULL,reference_type VARCHAR(60),reference_id BIGINT,is_read BOOLEAN NOT NULL DEFAULT FALSE,created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,dedupe_key VARCHAR(240) NOT NULL,UNIQUE(user_id,dedupe_key))");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_notifications_user_created ON notifications(user_id,created_at DESC,id DESC)");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_notifications_user_unread ON notifications(user_id,is_read,created_at DESC)");
                statement.execute("CREATE TABLE IF NOT EXISTS notification_outbox(notification_id BIGINT PRIMARY KEY REFERENCES notifications(id) ON DELETE CASCADE,status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','PROCESSING','PROCESSED')),created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,processed_at TIMESTAMPTZ,last_error TEXT)");
                statement.execute("CREATE TABLE IF NOT EXISTS notification_deliveries(id BIGSERIAL PRIMARY KEY,notification_id BIGINT NOT NULL REFERENCES notifications(id) ON DELETE CASCADE,channel VARCHAR(12) NOT NULL CHECK(channel IN ('IN_APP','EMAIL','SMS','PUSH')),status VARCHAR(12) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','SENT','FAILED','SKIPPED')),attempts SMALLINT NOT NULL DEFAULT 0,next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,sent_at TIMESTAMPTZ,last_error TEXT,updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,UNIQUE(notification_id,channel))");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_notification_deliveries_retry ON notification_deliveries(status,next_attempt_at)");
                statement.execute("CREATE TABLE IF NOT EXISTS notification_preferences(user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,email_enabled BOOLEAN NOT NULL DEFAULT TRUE,sms_enabled BOOLEAN NOT NULL DEFAULT FALSE,push_enabled BOOLEAN NOT NULL DEFAULT FALSE,updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)");
                statement.execute("CREATE TABLE IF NOT EXISTS notification_devices(id BIGSERIAL PRIMARY KEY,user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,device_token TEXT NOT NULL,platform VARCHAR(40) NOT NULL,last_used_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,UNIQUE(user_id,device_token))");
                statement.execute("CREATE INDEX IF NOT EXISTS idx_notification_devices_user ON notification_devices(user_id,last_used_at DESC)");
                statement.execute("CREATE OR REPLACE FUNCTION lr_create_notification(p_user BIGINT,p_type VARCHAR,p_title VARCHAR,p_message TEXT,p_ref_type VARCHAR,p_ref_id BIGINT,p_dedupe VARCHAR) RETURNS BIGINT LANGUAGE plpgsql AS $$ DECLARE n BIGINT; BEGIN IF p_user IS NULL THEN RETURN NULL; END IF; INSERT INTO notifications(user_id,type,title,message,reference_type,reference_id,dedupe_key) VALUES(p_user,p_type,p_title,p_message,p_ref_type,p_ref_id,p_dedupe) ON CONFLICT(user_id,dedupe_key) DO NOTHING RETURNING id INTO n; IF n IS NOT NULL THEN INSERT INTO notification_outbox(notification_id) VALUES(n) ON CONFLICT DO NOTHING; END IF; RETURN n; END $$");
                statement.execute("CREATE OR REPLACE FUNCTION lr_department_head_request_notification() RETURNS TRIGGER LANGUAGE plpgsql AS $$ DECLARE u RECORD; BEGIN FOR u IN SELECT id FROM users WHERE institution_id=NEW.institution_id AND role='INSTITUTION_ADMIN' AND is_active=TRUE LOOP PERFORM lr_create_notification(u.id,'DEPARTMENT_HEAD_REQUEST','Department Head approval requested','A new Department Head account request is waiting for review.','DEPARTMENT_HEAD_REQUEST',NEW.id,'department-head-request:'||NEW.id||':'||u.id); END LOOP; RETURN NEW; END $$");
                statement.execute("DROP TRIGGER IF EXISTS trg_department_head_request_notification ON department_head_requests");
                statement.execute("CREATE TRIGGER trg_department_head_request_notification AFTER INSERT ON department_head_requests FOR EACH ROW EXECUTE FUNCTION lr_department_head_request_notification()");
                statement.execute("CREATE OR REPLACE FUNCTION lr_booking_notification() RETURNS TRIGGER LANGUAGE plpgsql AS $$ DECLARE t VARCHAR; title_text VARCHAR; message_text TEXT; BEGIN IF NEW.status NOT IN ('CONFIRMED','REJECTED','CANCELLED') THEN RETURN NEW; END IF; IF TG_OP='UPDATE' AND OLD.status=NEW.status THEN RETURN NEW; END IF; t='BOOKING_'||NEW.status; title_text=CASE NEW.status WHEN 'CONFIRMED' THEN 'Booking confirmed' WHEN 'REJECTED' THEN 'Booking rejected' ELSE 'Booking cancelled' END; message_text=CASE NEW.status WHEN 'CONFIRMED' THEN 'Your equipment booking has been confirmed.' WHEN 'REJECTED' THEN 'Your equipment booking was rejected.' ELSE COALESCE(NULLIF(NEW.cancellation_reason,''),'Your equipment booking was cancelled.') END; PERFORM lr_create_notification(NEW.user_id,t,title_text,message_text,'BOOKING',NEW.id,'booking:'||NEW.id||':'||NEW.status); RETURN NEW; END $$");
                statement.execute("DROP TRIGGER IF EXISTS trg_booking_notification ON bookings");
                statement.execute("CREATE TRIGGER trg_booking_notification AFTER INSERT OR UPDATE ON bookings FOR EACH ROW EXECUTE FUNCTION lr_booking_notification()");
                statement.execute("CREATE OR REPLACE FUNCTION lr_waitlist_notification() RETURNS TRIGGER LANGUAGE plpgsql AS $$ BEGIN IF NEW.status='OFFERED' AND (TG_OP='INSERT' OR OLD.status IS DISTINCT FROM NEW.status) THEN PERFORM lr_create_notification(NEW.user_id,'WAITLIST_OFFER','Equipment waitlist offer','A requested equipment slot is available. Respond before the offer expires.','WAITLIST',NEW.id,'waitlist:'||NEW.id||':'||COALESCE(NEW.offer_expires_at::text,'offer')); END IF; RETURN NEW; END $$");
                statement.execute("DROP TRIGGER IF EXISTS trg_waitlist_notification ON equipment_waitlist");
                statement.execute("CREATE TRIGGER trg_waitlist_notification AFTER INSERT OR UPDATE ON equipment_waitlist FOR EACH ROW EXECUTE FUNCTION lr_waitlist_notification()");
                statement.execute("CREATE OR REPLACE FUNCTION lr_work_order_notification() RETURNS TRIGGER LANGUAGE plpgsql AS $$ DECLARE u RECORD; inst BIGINT; BEGIN IF NEW.type NOT IN ('PREVENTIVE','CALIBRATION') THEN RETURN NEW; END IF; SELECT owner_institution_id INTO inst FROM instruments WHERE id=NEW.equipment_id; FOR u IN SELECT id FROM users WHERE institution_id=inst AND role='LAB_MANAGER' AND is_active=TRUE LOOP PERFORM lr_create_notification(u.id,CASE NEW.type WHEN 'CALIBRATION' THEN 'CALIBRATION_WORK_ORDER' ELSE 'PREVENTIVE_WORK_ORDER' END,CASE NEW.type WHEN 'CALIBRATION' THEN 'Calibration work order created' ELSE 'Preventive maintenance work order created' END,NEW.title,'MAINTENANCE',NEW.id,'work-order:'||NEW.id||':'||u.id); END LOOP; RETURN NEW; END $$");
                statement.execute("DROP TRIGGER IF EXISTS trg_work_order_notification ON maintenance_work_orders");
                statement.execute("CREATE TRIGGER trg_work_order_notification AFTER INSERT ON maintenance_work_orders FOR EACH ROW EXECUTE FUNCTION lr_work_order_notification()");
                statement.execute("CREATE OR REPLACE FUNCTION lr_sharing_request_notification() RETURNS TRIGGER LANGUAGE plpgsql AS $$ DECLARE u RECORD; inst BIGINT; BEGIN IF TG_OP='INSERT' THEN IF NEW.status='PENDING' THEN FOR u IN SELECT id FROM users WHERE institution_id=NEW.requester_institution_id AND role='INSTITUTION_ADMIN' AND is_active=TRUE LOOP PERFORM lr_create_notification(u.id,'SHARING_REQUEST_SUBMITTED','Sharing request submitted','A sharing request is waiting for the institution review.','SHARING_REQUEST',NEW.id,'sharing:'||NEW.id||':submitted:'||u.id); END LOOP; END IF; RETURN NEW; END IF; IF OLD.status IS NOT DISTINCT FROM NEW.status THEN RETURN NEW; END IF; IF NEW.status='FORWARDED' THEN SELECT owner_institution_id INTO inst FROM instruments WHERE id=NEW.equipment_id; FOR u IN SELECT id FROM users WHERE institution_id=inst AND role='INSTITUTION_ADMIN' AND is_active=TRUE LOOP PERFORM lr_create_notification(u.id,'SHARING_REQUEST_FORWARDED','Sharing request forwarded','A partner institution forwarded an equipment access request for review.','SHARING_REQUEST',NEW.id,'sharing:'||NEW.id||':forwarded:'||u.id); END LOOP; ELSIF NEW.status IN ('APPROVED','REJECTED') THEN PERFORM lr_create_notification(NEW.requester_id,'SHARING_REQUEST_'||NEW.status,CASE NEW.status WHEN 'APPROVED' THEN 'Sharing request approved' ELSE 'Sharing request rejected' END,COALESCE(NULLIF(NEW.review_remarks,''),NULLIF(NEW.requester_review_remarks,''),CASE NEW.status WHEN 'APPROVED' THEN 'Your request was approved.' ELSE 'Your request was rejected.' END),'SHARING_REQUEST',NEW.id,'sharing:'||NEW.id||':'||NEW.status); END IF; RETURN NEW; END $$");
                statement.execute("DROP TRIGGER IF EXISTS trg_sharing_request_notification ON sharing_requests");
                statement.execute("CREATE TRIGGER trg_sharing_request_notification AFTER INSERT OR UPDATE ON sharing_requests FOR EACH ROW EXECUTE FUNCTION lr_sharing_request_notification()");
                statement.execute("CREATE OR REPLACE FUNCTION lr_agreement_revoked_notification() RETURNS TRIGGER LANGUAGE plpgsql AS $$ DECLARE g RECORD; BEGIN IF NEW.status='REVOKED' AND OLD.status IS DISTINCT FROM NEW.status THEN FOR g IN SELECT user_id FROM access_grants WHERE agreement_id=NEW.id LOOP PERFORM lr_create_notification(g.user_id,'AGREEMENT_REVOKED','Sharing agreement revoked',COALESCE(NULLIF(NEW.revocation_reason,''),'Access to shared equipment was revoked.'),'AGREEMENT',NEW.id,'agreement:'||NEW.id||':revoked:'||g.user_id); END LOOP; END IF; RETURN NEW; END $$");
                statement.execute("DROP TRIGGER IF EXISTS trg_agreement_revoked_notification ON sharing_agreements");
                statement.execute("CREATE TRIGGER trg_agreement_revoked_notification AFTER UPDATE ON sharing_agreements FOR EACH ROW EXECUTE FUNCTION lr_agreement_revoked_notification()");
                statement.execute("CREATE OR REPLACE FUNCTION lr_grant_revoked_notification() RETURNS TRIGGER LANGUAGE plpgsql AS $$ BEGIN IF NEW.revoked_at IS NOT NULL AND OLD.revoked_at IS NULL THEN PERFORM lr_create_notification(NEW.user_id,'GRANT_REVOKED','Equipment access revoked',COALESCE(NULLIF(NEW.revocation_reason,''),'Your equipment access grant was revoked.'),'AGREEMENT',NEW.agreement_id,'grant:'||NEW.id||':revoked'); END IF; RETURN NEW; END $$");
                statement.execute("DROP TRIGGER IF EXISTS trg_grant_revoked_notification ON access_grants");
                statement.execute("CREATE TRIGGER trg_grant_revoked_notification AFTER UPDATE ON access_grants FOR EACH ROW EXECUTE FUNCTION lr_grant_revoked_notification()");
            }
            log.info("DATABASE_CONNECTED provider=PostgreSQL url={}", url);
            migrateLegacySqlite();
        } catch (ClassNotFoundException | SQLException exception) {
            log.error("DATABASE_STARTUP_FAILED provider=PostgreSQL url={} reason={}", url, exception.getMessage());
            throw new IllegalStateException("Could not initialize PostgreSQL. Check DB_URL, DB_USER, DB_PASSWORD, and that the database exists.", exception);
        }
    }

    public Connection open() throws SQLException {
        return dataSource.getConnection();
    }

    @PreDestroy
    void closePool() { dataSource.close(); }

    private void migrateLegacySqlite() {
        String legacyPath = System.getenv().getOrDefault("DB_PATH", "lab-resource.sqlite");
        if (!Files.isRegularFile(Path.of(legacyPath))) return;
        int migrated = 0;
        try {
            Class.forName("org.sqlite.JDBC");
            try (Connection sqlite = DriverManager.getConnection("jdbc:sqlite:" + legacyPath);
                 Statement metadata = sqlite.createStatement();
                 ResultSet columns = metadata.executeQuery("PRAGMA table_info(users)")) {
                boolean hasApproval = false;
                boolean hasCreatedAt = false;
                while (columns.next()) {
                    hasApproval |= "is_approved".equals(columns.getString("name"));
                    hasCreatedAt |= "created_at".equals(columns.getString("name"));
                }
                String select = "SELECT name, email, password_hash, password_salt" +
                    (hasApproval ? ", is_approved" : "") + (hasCreatedAt ? ", created_at" : "") + " FROM users";
                try (Statement oldUsers = sqlite.createStatement(); ResultSet rows = oldUsers.executeQuery(select);
                     Connection postgres = open();
                     PreparedStatement insert = postgres.prepareStatement("""
                         INSERT INTO users (name, email, password_hash, password_salt, is_approved, created_at, role)
                         VALUES (?, ?, ?, ?, ?, COALESCE(?::timestamptz, CURRENT_TIMESTAMP), 'RESEARCHER_STUDENT')
                         ON CONFLICT (email) DO NOTHING
                         """)) {
                    while (rows.next()) {
                        insert.setString(1, rows.getString("name"));
                        insert.setString(2, rows.getString("email").trim().toLowerCase(java.util.Locale.ROOT));
                        insert.setString(3, rows.getString("password_hash"));
                        insert.setString(4, rows.getString("password_salt"));
                        insert.setBoolean(5, hasApproval && rows.getBoolean("is_approved"));
                        insert.setString(6, hasCreatedAt ? rows.getString("created_at") : null);
                        migrated += insert.executeUpdate();
                    }
                }
            }
            log.info("SQLITE_MIGRATION_FINISHED source={} users_migrated={}", legacyPath, migrated);
        } catch (ClassNotFoundException | SQLException exception) {
            log.error("SQLITE_MIGRATION_FAILED source={} reason={}", legacyPath, exception.getMessage());
            throw new IllegalStateException("Could not migrate existing SQLite user accounts into PostgreSQL.", exception);
        }
    }
}
