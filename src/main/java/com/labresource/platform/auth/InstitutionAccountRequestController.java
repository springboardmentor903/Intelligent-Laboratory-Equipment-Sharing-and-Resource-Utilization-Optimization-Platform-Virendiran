package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.sql.*;
import java.util.*;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/institution-account-requests")
public class InstitutionAccountRequestController {
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private final PostgresDatabase database;
    private final PasswordHasher passwords;

    public InstitutionAccountRequestController(PostgresDatabase database, PasswordHasher passwords) {
        this.database = database;
        this.passwords = passwords;
    }

    @PostMapping
    public ResponseEntity<?> submit(@RequestBody(required = false) Request request) {
        if (request == null || request.name() == null || request.name().trim().length() < 2 || request.name().trim().length() > 80
                || request.email() == null || !EMAIL.matcher(request.email().trim()).matches() || request.email().trim().length() > 254
                || request.password() == null || request.password().length() < 8 || request.password().length() > 128
                || request.institutionId() == null || request.institutionId() < 1
                || request.departmentId() == null || request.departmentId() < 1
                || request.phone() != null && request.phone().length() > 40) {
            return ResponseEntity.badRequest().body(Map.of("error", "Name, valid email, password, institution, and department are required."));
        }
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        String salt = passwords.newSalt();
        try (Connection c = database.open()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement p = c.prepareStatement("SELECT 1 FROM departments WHERE id=? AND institution_id=? AND is_active=TRUE")) {
                    p.setLong(1, request.departmentId());
                    p.setLong(2, request.institutionId());
                    try (ResultSet rs = p.executeQuery()) {
                        if (!rs.next()) return rollback(c, 400, "Choose an active department from the selected institution.");
                    }
                }
                long userId;
                try (PreparedStatement p = c.prepareStatement("INSERT INTO users(name,email,password_hash,password_salt,is_approved,is_active,institution_id,department_id,phone,role) VALUES(?,?,?,?,FALSE,TRUE,?,?,?,'LAB_TECHNICIAN') RETURNING id")) {
                    p.setString(1, request.name().trim());
                    p.setString(2, email);
                    p.setString(3, passwords.hash(request.password(), salt));
                    p.setString(4, salt);
                    p.setLong(5, request.institutionId());
                    p.setLong(6, request.departmentId());
                    p.setString(7, request.phone());
                    try (ResultSet rs = p.executeQuery()) { rs.next(); userId = rs.getLong(1); }
                }
                try (PreparedStatement p = c.prepareStatement("SELECT id FROM users WHERE institution_id=? AND role='INSTITUTION_ADMIN' AND is_active=TRUE")) {
                    p.setLong(1, request.institutionId());
                    try (ResultSet rs = p.executeQuery()) {
                        while (rs.next()) {
                            try (PreparedStatement n = c.prepareStatement("SELECT lr_create_notification(?, 'LAB_TECHNICIAN_REQUEST', 'Lab Technician approval requested', 'A new Lab Technician account is waiting for institution approval.', 'INSTITUTION_USER_REQUEST', ?, ?)")) {
                                n.setLong(1, rs.getLong(1));
                                n.setLong(2, userId);
                                n.setString(3, "lab-technician-request:" + userId + ":" + rs.getLong(1));
                                n.execute();
                            }
                        }
                    }
                }
                c.commit();
                return ResponseEntity.status(201).body(Map.of("status", "PENDING", "message", "Lab Technician account request sent. An Institution Administrator must approve it before sign-in."));
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                if (e instanceof SQLException sql && "23505".equals(sql.getSQLState()))
                    return ResponseEntity.status(409).body(Map.of("error", "An account with that email already exists."));
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not submit Lab Technician account request.", e);
        }
    }

    @GetMapping
    public ResponseEntity<?> pending(HttpSession session) {
        User actor = institutionAdmin(session);
        try (Connection c = database.open(); PreparedStatement p = c.prepareStatement("SELECT u.id,u.name,u.email,i.name,d.name,u.created_at FROM users u JOIN institutions i ON i.id=u.institution_id LEFT JOIN departments d ON d.id=u.department_id WHERE u.institution_id=? AND u.role='LAB_TECHNICIAN' AND u.is_approved=FALSE AND u.is_active=TRUE ORDER BY u.created_at,u.id")) {
            p.setLong(1, actor.institutionId());
            try (ResultSet rs = p.executeQuery()) {
                List<Map<String, Object>> items = new ArrayList<>();
                while (rs.next()) items.add(Map.of("requestId", rs.getLong(1), "userId", rs.getLong(1), "requestType", "LAB_TECHNICIAN", "name", rs.getString(2), "email", rs.getString(3), "institution", rs.getString(4), "department", Objects.toString(rs.getString(5), "No department"), "createdAt", rs.getObject(6).toString()));
                return ResponseEntity.ok(Map.of("items", items));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load Lab Technician account requests.", e);
        }
    }

    @PostMapping("/{userId}/approve")
    public ResponseEntity<?> approve(@PathVariable long userId, HttpSession session) {
        User actor = institutionAdmin(session);
        if (userId < 1) return ResponseEntity.badRequest().body(Map.of("error", "A valid account is required."));
        try (Connection c = database.open(); PreparedStatement p = c.prepareStatement("UPDATE users SET is_approved=TRUE,is_active=TRUE,approval_rejection_reason=NULL,approval_reviewed_at=CURRENT_TIMESTAMP,approval_reviewed_by=? WHERE id=? AND institution_id=? AND role='LAB_TECHNICIAN' AND is_approved=FALSE AND is_active=TRUE RETURNING name,email")) {
            p.setLong(1, actor.id()); p.setLong(2, userId); p.setLong(3, actor.institutionId());
            try (ResultSet rs = p.executeQuery()) {
                if (!rs.next()) return ResponseEntity.notFound().build();
                return ResponseEntity.ok(Map.of("status", "APPROVED", "name", rs.getString(1), "email", rs.getString(2)));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not approve Lab Technician account.", e);
        }
    }

    @PostMapping("/{userId}/reject")
    public ResponseEntity<?> reject(@PathVariable long userId, @RequestBody(required = false) Map<String, String> body, HttpSession session) {
        User actor = institutionAdmin(session);
        String reason = body == null ? "" : Objects.toString(body.get("reason"), "").trim();
        if (reason.isBlank() || reason.length() > 1000) return ResponseEntity.badRequest().body(Map.of("error", "A rejection reason of up to 1,000 characters is required."));
        try (Connection c = database.open(); PreparedStatement p = c.prepareStatement("UPDATE users SET is_active=FALSE,approval_rejection_reason=?,approval_reviewed_at=CURRENT_TIMESTAMP,approval_reviewed_by=? WHERE id=? AND institution_id=? AND role='LAB_TECHNICIAN' AND is_approved=FALSE AND is_active=TRUE RETURNING name,email")) {
            p.setString(1, reason); p.setLong(2, actor.id()); p.setLong(3, userId); p.setLong(4, actor.institutionId());
            try (ResultSet rs = p.executeQuery()) {
                if (!rs.next()) return ResponseEntity.notFound().build();
                return ResponseEntity.ok(Map.of("status", "REJECTED", "name", rs.getString(1), "email", rs.getString(2)));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not reject Lab Technician account.", e);
        }
    }

    private User institutionAdmin(HttpSession session) {
        Object value = session.getAttribute("authenticatedUser");
        if (!(value instanceof User user)) throw new AuthService.AuthException(401, "Sign in first.");
        if (!"INSTITUTION_ADMIN".equals(user.role()) || user.institutionId() == null) throw new AuthService.AuthException(403, "Institution Administrator access for your institution is required.");
        return user;
    }

    private ResponseEntity<?> rollback(Connection c, int status, String message) throws SQLException {
        c.rollback();
        return ResponseEntity.status(status).body(Map.of("error", message));
    }

    public record Request(String name, String email, String password, String phone, Long institutionId, Long departmentId) { }
}
