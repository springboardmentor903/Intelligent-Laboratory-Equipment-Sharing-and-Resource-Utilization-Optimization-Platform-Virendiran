package com.labresource.platform.auth;

import org.springframework.stereotype.Repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Repository
public class UserRepository {
    private final PostgresDatabase database;

    public UserRepository(PostgresDatabase database) { this.database = database; }

    public Optional<StoredUser> findByEmail(String email) {
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement(
                 "SELECT u.id,u.name,u.email,u.password_hash,u.password_salt,u.is_approved,u.is_active,u.institution_id,i.name AS institution_name,u.role FROM users u LEFT JOIN institutions i ON i.id=u.institution_id WHERE u.email = ?")) {
            statement.setString(1, email);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) return Optional.empty();
                return Optional.of(new StoredUser(
                    mapUser(result),
                    result.getString("password_hash"), result.getString("password_salt"), result.getBoolean("is_approved"),result.getBoolean("is_active")));
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not look up the user in PostgreSQL.", exception);
        }
    }

    public Optional<User> findActiveById(long id){
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("SELECT u.id,u.name,u.email,u.institution_id,i.name AS institution_name,u.role FROM users u LEFT JOIN institutions i ON i.id=u.institution_id WHERE u.id=? AND u.is_active=TRUE AND u.is_approved=TRUE")){p.setLong(1,id);try(ResultSet rs=p.executeQuery()){return rs.next()?Optional.of(mapUser(rs)):Optional.empty();}}
        catch(SQLException e){throw new IllegalStateException("Could not refresh the signed-in account.",e);}
    }

    public User insert(String name, String email, String passwordHash, String salt, Long institutionId, Long departmentId, String phone, String role, boolean approved) throws SQLException {
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement(
                 "INSERT INTO users (name, email, password_hash, password_salt, institution_id, department_id, phone, role, is_approved, is_active) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, TRUE) RETURNING id")) {
            statement.setString(1, name);
            statement.setString(2, email);
            statement.setString(3, passwordHash);
            statement.setString(4, salt);
            if (institutionId == null) statement.setNull(5, java.sql.Types.BIGINT); else statement.setLong(5, institutionId);
            if (departmentId == null) statement.setNull(6, java.sql.Types.BIGINT); else statement.setLong(6, departmentId);
            statement.setString(7, phone);
            statement.setString(8, role);
            statement.setBoolean(9, approved);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw new SQLException("PostgreSQL did not return the inserted user id.");
                return new User(result.getLong(1), name, email, institutionId, null, role);
            }
        }
    }

    public List<Institution> findInstitutions() {
        try (Connection c=database.open(); PreparedStatement p=c.prepareStatement("SELECT id,name FROM institutions ORDER BY name"); ResultSet rs=p.executeQuery()) {
            List<Institution> result=new ArrayList<>(); while(rs.next())result.add(new Institution(rs.getLong(1),rs.getString(2))); return result;
        } catch(SQLException e) { throw new IllegalStateException("Could not load institutions.",e); }
    }

    public boolean institutionExists(long id) {
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("SELECT 1 FROM institutions WHERE id=?")){p.setLong(1,id);try(ResultSet rs=p.executeQuery()){return rs.next();}}
        catch(SQLException e){throw new IllegalStateException("Could not verify institution.",e);}
    }

    public boolean departmentBelongsTo(long departmentId,long institutionId){try(Connection c=database.open();PreparedStatement p=c.prepareStatement("SELECT 1 FROM departments WHERE id=? AND institution_id=? AND is_active=TRUE")){p.setLong(1,departmentId);p.setLong(2,institutionId);try(ResultSet r=p.executeQuery()){return r.next();}}catch(SQLException e){throw new IllegalStateException("Could not verify department.",e);}}

    public Optional<Long> findInstitutionId(String name) {
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("SELECT id FROM institutions WHERE LOWER(name)=LOWER(?)")){p.setString(1,name.trim());try(ResultSet rs=p.executeQuery()){return rs.next()?Optional.of(rs.getLong(1)):Optional.empty();}}
        catch(SQLException e){throw new IllegalStateException("Could not look up institution.",e);}
    }

    public long findOrCreateInstitutionId(String rawName) throws SQLException {
        String name = rawName == null ? "" : rawName.trim().replaceAll("\\s+", " ");
        if (name.isBlank() || name.length() > 160) throw new SQLException("Institution name must contain 1 to 160 characters.");
        try (Connection c = database.open()) {
            c.setAutoCommit(false);
            try {
                String normalized = name.toLowerCase(Locale.ROOT);
                try (PreparedStatement lock = c.prepareStatement("SELECT pg_advisory_xact_lock(hashtext(?))")) {
                    lock.setString(1, normalized);
                    lock.execute();
                }
                try (PreparedStatement find = c.prepareStatement("SELECT id FROM institutions WHERE LOWER(name)=? ORDER BY id LIMIT 1")) {
                    find.setString(1, normalized);
                    try (ResultSet row = find.executeQuery()) {
                        if (row.next()) {
                            long id = row.getLong(1);
                            c.commit();
                            return id;
                        }
                    }
                }
                try (PreparedStatement insert = c.prepareStatement("INSERT INTO institutions(name) VALUES (?) ON CONFLICT (name) DO NOTHING RETURNING id")) {
                    insert.setString(1, name);
                    try (ResultSet row = insert.executeQuery()) {
                        if (row.next()) {
                            long id = row.getLong(1);
                            c.commit();
                            return id;
                        }
                    }
                }
                try (PreparedStatement find = c.prepareStatement("SELECT id FROM institutions WHERE LOWER(name)=? ORDER BY id LIMIT 1")) {
                    find.setString(1, normalized);
                    try (ResultSet row = find.executeQuery()) {
                        if (row.next()) {
                            long id = row.getLong(1);
                            c.commit();
                            return id;
                        }
                    }
                }
                throw new SQLException("Could not save the institution name.");
            } catch (SQLException | RuntimeException e) {
                try { c.rollback(); } catch (SQLException ignored) { }
                throw e;
            }
        }
    }

    static User mapUser(ResultSet row) throws SQLException {
        long institutionId=row.getLong("institution_id"); Long id=row.wasNull()?null:institutionId;
        return new User(row.getLong("id"),row.getString("name"),row.getString("email"),id,row.getString("institution_name"),row.getString("role"));
    }

    public List<PendingUser> findPendingUsers() {
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement(
                 "SELECT id, name, email, created_at FROM users WHERE is_approved = FALSE AND role='RESEARCHER_STUDENT' ORDER BY created_at, id");
             ResultSet rows = statement.executeQuery()) {
            var pending = new ArrayList<PendingUser>();
            while (rows.next()) pending.add(new PendingUser(rows.getLong("id"), rows.getString("name"),
                rows.getString("email"), rows.getString("created_at")));
            return pending;
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not load pending accounts from PostgreSQL.", exception);
        }
    }

    public Optional<PendingUser> approve(long id) {
        try (Connection connection = database.open();
             PreparedStatement statement = connection.prepareStatement("""
                 UPDATE users SET is_approved = TRUE, is_active=TRUE WHERE id = ? AND is_approved = FALSE AND role='RESEARCHER_STUDENT'
                 RETURNING id, name, email, created_at
                 """)) {
            statement.setLong(1, id);
            try (ResultSet row = statement.executeQuery()) {
                if (!row.next()) return Optional.empty();
                return Optional.of(new PendingUser(row.getLong("id"), row.getString("name"),
                    row.getString("email"), row.getString("created_at")));
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not approve the account in PostgreSQL.", exception);
        }
    }

    public record StoredUser(User user, String passwordHash, String salt, boolean approved,boolean active) { }
    public record PendingUser(long id, String name, String email, String createdAt) { }
}
