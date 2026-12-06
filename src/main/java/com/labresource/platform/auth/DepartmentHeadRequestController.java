package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.sql.*;
import java.util.*;

@RestController
@RequestMapping("/api/department-head-requests")
public class DepartmentHeadRequestController {
    private final PostgresDatabase database;
    private final PasswordHasher passwords;

    public DepartmentHeadRequestController(PostgresDatabase database, PasswordHasher passwords) {
        this.database = database;
        this.passwords = passwords;
    }

    @PostMapping
    public ResponseEntity<?> submit(@RequestBody(required=false) Request request) {
        if (request == null || request.name()==null || request.name().trim().length()<2 || request.name().trim().length()>80 || request.email()==null || !request.email().matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") || request.password()==null || request.password().length()<8 || request.password().length()>128 || request.institutionId()==null || request.departmentName()==null || request.departmentName().trim().isBlank() || request.departmentName().trim().length()>120 || request.departmentCode()==null || request.departmentCode().trim().isBlank() || request.departmentCode().trim().length()>40 || request.phone()!=null&&request.phone().length()>40)
            return ResponseEntity.badRequest().body(Map.of("error","Name, email, password, existing institution, department name and department code are required."));
        String email=request.email().trim().toLowerCase(Locale.ROOT), salt=passwords.newSalt();
        try(Connection c=database.open()) {
            c.setAutoCommit(false);
            try {
                try(PreparedStatement p=c.prepareStatement("SELECT 1 FROM institutions WHERE id=?")){p.setLong(1,request.institutionId());try(ResultSet rs=p.executeQuery()){if(!rs.next())return rollback(c,400,"Choose an existing institution.");}}
                long userId;
                try(PreparedStatement p=c.prepareStatement("INSERT INTO users(name,email,password_hash,password_salt,is_approved,is_active,institution_id,phone,role) VALUES(?,?,?,?,FALSE,FALSE,?,?, 'DEPARTMENT_HEAD') RETURNING id")){p.setString(1,request.name().trim());p.setString(2,email);p.setString(3,passwords.hash(request.password(),salt));p.setString(4,salt);p.setLong(5,request.institutionId());p.setString(6,request.phone());try(ResultSet rs=p.executeQuery()){rs.next();userId=rs.getLong(1);}}
                long departmentId;
                try(PreparedStatement p=c.prepareStatement("INSERT INTO departments(institution_id,name,code,is_active) VALUES(?,?,?,FALSE) RETURNING id")){p.setLong(1,request.institutionId());p.setString(2,request.departmentName().trim());p.setString(3,request.departmentCode().trim().toUpperCase(Locale.ROOT));try(ResultSet rs=p.executeQuery()){rs.next();departmentId=rs.getLong(1);}}
                try(PreparedStatement p=c.prepareStatement("INSERT INTO department_head_requests(user_id,department_id,institution_id) VALUES(?,?,?)")){p.setLong(1,userId);p.setLong(2,departmentId);p.setLong(3,request.institutionId());p.executeUpdate();}
                c.commit();return ResponseEntity.status(201).body(Map.of("status","PENDING","message","Your department head request is awaiting institution administrator approval."));
            } catch(SQLException|RuntimeException e) { c.rollback();if(e instanceof SQLException sql && "23505".equals(sql.getSQLState()))return ResponseEntity.status(409).body(Map.of("error","That email or department code is already registered."));throw e; }
        } catch(SQLException e){throw new IllegalStateException("Could not submit department head request.",e);}
    }

    @GetMapping
    public ResponseEntity<?> pending(HttpSession session){User actor=current(session);boolean system=isSystem(session);if(!system&&!institutionAdmin(actor))return denied();
        String scope=system?"":" AND r.institution_id=?";
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("SELECT r.id,u.id,u.name,u.email,i.name,d.name,d.code,r.created_at FROM department_head_requests r JOIN users u ON u.id=r.user_id JOIN institutions i ON i.id=r.institution_id JOIN departments d ON d.id=r.department_id WHERE r.status='PENDING'"+scope+" ORDER BY r.created_at")){
            if(!system)p.setLong(1,actor.institutionId());try(ResultSet rs=p.executeQuery()){List<Map<String,Object>> items=new ArrayList<>();while(rs.next())items.add(Map.of("requestId",rs.getLong(1),"userId",rs.getLong(2),"name",rs.getString(3),"email",rs.getString(4),"institution",rs.getString(5),"department",rs.getString(6),"departmentCode",rs.getString(7),"createdAt",rs.getObject(8).toString()));return ResponseEntity.ok(Map.of("items",items));}
        }catch(SQLException e){throw new IllegalStateException("Could not load department head requests.",e);}
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<?> approve(@PathVariable long id,HttpSession session){return decide(id,true,null,session);}
    @PostMapping("/{id}/reject")
    public ResponseEntity<?> reject(@PathVariable long id,@RequestBody(required=false) Map<String,String> body,HttpSession session){String reason=body==null?"":body.getOrDefault("reason","").trim();if(reason.isBlank())return ResponseEntity.badRequest().body(Map.of("error","A rejection reason is required."));return decide(id,false,reason,session);}

    private ResponseEntity<?> decide(long id,boolean approve,String reason,HttpSession session){User actor=current(session);boolean system=isSystem(session);if(!system&&!institutionAdmin(actor))return denied();
        try(Connection c=database.open()){c.setAutoCommit(false);try(PreparedStatement p=c.prepareStatement("SELECT r.user_id,r.department_id,r.institution_id FROM department_head_requests r WHERE r.id=? AND r.status='PENDING' FOR UPDATE")){p.setLong(1,id);try(ResultSet rs=p.executeQuery()){if(!rs.next()){c.rollback();return ResponseEntity.notFound().build();}long uid=rs.getLong(1),did=rs.getLong(2),iid=rs.getLong(3);if(!system&&actor.institutionId()!=iid){c.rollback();return denied();}
            if(approve){try(PreparedStatement d=c.prepareStatement("UPDATE departments SET is_active=TRUE,head_user_id=? WHERE id=? AND (head_user_id IS NULL OR head_user_id=?)")){d.setLong(1,uid);d.setLong(2,did);d.setLong(3,uid);if(d.executeUpdate()!=1){c.rollback();return ResponseEntity.status(409).body(Map.of("error","This department already has a different department head."));}}
                try(PreparedStatement u=c.prepareStatement("UPDATE users SET is_approved=TRUE,is_active=TRUE,department_id=? WHERE id=?")){u.setLong(1,did);u.setLong(2,uid);u.executeUpdate();}
            } else {try(PreparedStatement d=c.prepareStatement("UPDATE departments SET head_user_id=NULL WHERE id=? AND head_user_id=?")){d.setLong(1,did);d.setLong(2,uid);d.executeUpdate();}try(PreparedStatement u=c.prepareStatement("DELETE FROM users WHERE id=?")){u.setLong(1,uid);u.executeUpdate();}try(PreparedStatement d=c.prepareStatement("DELETE FROM departments d WHERE d.id=? AND d.is_active=FALSE AND d.head_user_id IS NULL AND NOT EXISTS(SELECT 1 FROM instruments i WHERE i.department_id=d.id) AND NOT EXISTS(SELECT 1 FROM users u WHERE u.department_id=d.id)")){d.setLong(1,did);d.executeUpdate();}}
            try(PreparedStatement r=c.prepareStatement("UPDATE department_head_requests SET status=?,reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP,decision_reason=? WHERE id=?")){r.setString(1,approve?"APPROVED":"REJECTED");if(actor==null)r.setNull(2,Types.BIGINT);else r.setLong(2,actor.id());r.setString(3,reason);r.setLong(4,id);r.executeUpdate();}
            c.commit();return ResponseEntity.ok(Map.of("status",approve?"APPROVED":"REJECTED"));}}}
        catch(SQLException e){throw new IllegalStateException("Could not decide department head request.",e);}}
    private ResponseEntity<?> rollback(Connection c,int status,String message)throws SQLException{c.rollback();return ResponseEntity.status(status).body(Map.of("error",message));}
    private User current(HttpSession s){return s.getAttribute("authenticatedUser") instanceof User u?u:null;}
    private boolean isSystem(HttpSession s){return Boolean.TRUE.equals(s.getAttribute("authenticatedAdmin"));}
    private boolean institutionAdmin(User u){return u!=null&&"INSTITUTION_ADMIN".equals(u.role())&&u.institutionId()!=null;}
    private ResponseEntity<?> denied(){return ResponseEntity.status(403).body(Map.of("error","Institution Administrator or System Administrator access is required."));}
    public record Request(String name,String email,String password,String phone,Long institutionId,String departmentName,String departmentCode){}
}
