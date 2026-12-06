package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@RestController
@RequestMapping("/api/admin")
public class InstitutionAdminController {
    private static final Set<String> ASSIGNABLE_ROLES=Set.of("RESEARCHER_STUDENT","LAB_TECHNICIAN","DEPARTMENT_HEAD","LAB_MANAGER");
    private final PostgresDatabase database;
    public InstitutionAdminController(PostgresDatabase database) { this.database=database; }

    @GetMapping("/users")
    public ResponseEntity<?> users(@RequestParam(required=false) String q,HttpSession session) {
        User actor=currentUser(session); if(!isSystemAdmin(session)&&!isInstitutionAdmin(actor))return denied();
        String term=q==null||q.isBlank()?null:"%"+q.trim()+"%";
        String scope=isSystemAdmin(session)?"":" AND u.institution_id=?";
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("SELECT u.id,u.name,u.email,u.role,i.id AS institution_id,i.name AS institution_name,u.is_approved,u.is_active,u.department_id,d.name,u.created_at FROM users u LEFT JOIN institutions i ON i.id=u.institution_id LEFT JOIN departments d ON d.id=u.department_id WHERE (?::text IS NULL OR u.email ILIKE ? OR u.name ILIKE ?)"+scope+(isSystemAdmin(session)?"":" AND u.role NOT IN ('INSTITUTION_ADMIN','SYSTEM_ADMIN')")+" ORDER BY u.created_at DESC LIMIT 200")){
            p.setString(1,term);p.setString(2,term);p.setString(3,term);if(!isSystemAdmin(session))p.setLong(4,actor.institutionId());java.util.List<Map<String,Object>> result=new java.util.ArrayList<>();try(ResultSet rs=p.executeQuery()){while(rs.next()){Map<String,Object> row=new java.util.LinkedHashMap<>();row.put("id",rs.getLong(1));row.put("name",rs.getString(2));row.put("email",rs.getString(3));row.put("role",rs.getString(4));row.put("institutionId",rs.getObject(5));row.put("institutionName",rs.getString(6));row.put("approved",rs.getBoolean(7));row.put("active",rs.getBoolean(8));row.put("departmentId",rs.getObject(9));row.put("departmentName",rs.getString(10));row.put("createdAt",rs.getObject(11).toString());result.add(row);}}return ResponseEntity.ok(Map.of("items",result));
        }catch(SQLException e){throw new IllegalStateException("Could not load accounts for system administration.",e);}
    }

    @PostMapping("/institutions")
    public ResponseEntity<?> createInstitution(@RequestBody(required=false) InstitutionBody body,HttpSession session) {
        if(!isSystemAdmin(session))return denied();
        String name=body==null||body.getName()==null?"":body.getName().trim();
        if(name.length()<2||name.length()>160)return ResponseEntity.badRequest().body(Map.of("error","Institution name must contain 2 to 160 characters."));
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("INSERT INTO institutions(name) VALUES (?) ON CONFLICT(name) DO NOTHING RETURNING id,name")){
            p.setString(1,name);try(ResultSet rs=p.executeQuery()){if(!rs.next())return ResponseEntity.status(409).body(Map.of("error","That institution already exists."));return ResponseEntity.status(201).body(new Institution(rs.getLong(1),rs.getString(2)));}
        }catch(SQLException e){throw new IllegalStateException("Could not create institution.",e);}
    }

    @PutMapping("/users/{userId}/affiliation")
    public ResponseEntity<?> setAffiliation(@PathVariable long userId,@RequestBody(required=false) AffiliationBody body,HttpSession session) {
        User actor=currentUser(session); boolean system=isSystemAdmin(session);
        if(!system&&!isInstitutionAdmin(actor))return denied();
        if(body==null||body.getRole()==null)return ResponseEntity.badRequest().body(Map.of("error","Institution and role are required."));
        String role=body.getRole().trim().toUpperCase(Locale.ROOT);
        if(!ASSIGNABLE_ROLES.contains(role)&&!(system&&"INSTITUTION_ADMIN".equals(role)))return ResponseEntity.badRequest().body(Map.of("error","Institution administrators may assign researcher/student, department head, lab technician or lab manager roles. System administrators may also assign Institution Administrator."));
        Long institutionId=system?body.getInstitutionId():actor.institutionId();
        if(institutionId==null||institutionId<1)return ResponseEntity.badRequest().body(Map.of("error","A valid institutionId is required."));
        if("DEPARTMENT_HEAD".equals(role)&&(body.getDepartmentId()==null||body.getDepartmentId()<1))return ResponseEntity.badRequest().body(Map.of("error","Assign a department to a Department Head."));
        try(Connection c=database.open()){
            c.setAutoCommit(false);
            if(body.getDepartmentId()!=null)try(PreparedStatement check=c.prepareStatement("SELECT 1 FROM departments WHERE id=? AND institution_id=? AND is_active=TRUE")){check.setLong(1,body.getDepartmentId());check.setLong(2,institutionId);try(ResultSet rs=check.executeQuery()){if(!rs.next())return ResponseEntity.badRequest().body(Map.of("error","Choose a department at the assigned institution."));}}
            Long oldDepartment=null;try(PreparedStatement old=c.prepareStatement("SELECT department_id FROM users WHERE id=? AND (? OR institution_id=?) AND (? OR id<>?)")){old.setLong(1,userId);old.setBoolean(2,system);old.setLong(3,institutionId);old.setBoolean(4,system);old.setLong(5,actor==null?0:actor.id());try(ResultSet rs=old.executeQuery()){if(!rs.next()){c.rollback();return ResponseEntity.notFound().build();}Object d=rs.getObject(1);if(d!=null)oldDepartment=((Number)d).longValue();}}
            if("DEPARTMENT_HEAD".equals(role)){try(PreparedStatement head=c.prepareStatement("SELECT head_user_id FROM departments WHERE id=?")){head.setLong(1,body.getDepartmentId());try(ResultSet rs=head.executeQuery()){if(rs.next()){long current=rs.getLong(1);if(!rs.wasNull()&&current!=userId){c.rollback();return ResponseEntity.status(409).body(Map.of("error","That department already has a department head."));}}}}}
            try(PreparedStatement p=c.prepareStatement("UPDATE users SET institution_id=?::bigint,role=?,department_id=? WHERE id=? AND (? OR institution_id=?) AND (? OR id<>?) RETURNING id,name,email,institution_id,role")){
            p.setLong(1,institutionId);p.setString(2,role);if(body.getDepartmentId()==null)p.setNull(3,java.sql.Types.BIGINT);else p.setLong(3,body.getDepartmentId());p.setLong(4,userId);p.setBoolean(5,system);p.setLong(6,institutionId);p.setBoolean(7,system);p.setLong(8,actor==null?0:actor.id());try(ResultSet rs=p.executeQuery()){if(!rs.next()){c.rollback();return ResponseEntity.notFound().build();}Map<String,Object> response=Map.of("id",rs.getLong(1),"name",rs.getString(2),"email",rs.getString(3),"institutionId",rs.getLong(4),"role",rs.getString(5));if(oldDepartment!=null&&!Objects.equals(oldDepartment,body.getDepartmentId()))try(PreparedStatement clear=c.prepareStatement("UPDATE departments SET head_user_id=NULL WHERE id=? AND head_user_id=?")){clear.setLong(1,oldDepartment);clear.setLong(2,userId);clear.executeUpdate();}if("DEPARTMENT_HEAD".equals(role))try(PreparedStatement set=c.prepareStatement("UPDATE departments SET head_user_id=? WHERE id=?")){set.setLong(1,userId);set.setLong(2,body.getDepartmentId());set.executeUpdate();}c.commit();return ResponseEntity.ok(response);}}
        }catch(SQLException e){if("23503".equals(e.getSQLState()))return ResponseEntity.badRequest().body(Map.of("error","Institution not found."));throw new IllegalStateException("Could not assign institutional role.",e);}
    }

    @PostMapping("/institution-users/{userId}/approve")
    public ResponseEntity<?> approveInstitutionUser(@PathVariable long userId,HttpSession session) {
        User actor=currentUser(session);
        if(!isInstitutionAdmin(actor))return denied();
        if(userId<1)return ResponseEntity.badRequest().body(Map.of("error","A valid user account is required."));
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("UPDATE users SET is_approved=TRUE,is_active=TRUE,approval_rejection_reason=NULL,approval_reviewed_at=CURRENT_TIMESTAMP,approval_reviewed_by=? WHERE id=? AND institution_id=? AND role IN ('RESEARCHER_STUDENT','LAB_TECHNICIAN') AND is_approved=FALSE AND is_active=TRUE RETURNING id,name,email,role")){
            p.setLong(1,actor.id());p.setLong(2,userId);p.setLong(3,actor.institutionId());
            try(ResultSet rs=p.executeQuery()){
                if(!rs.next())return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error","No pending researcher or Lab Technician account was found in your institution."));
                return ResponseEntity.ok(Map.of("status","APPROVED","userId",rs.getLong(1),"name",rs.getString(2),"email",rs.getString(3),"role",rs.getString(4)));
            }
        }catch(SQLException e){throw new IllegalStateException("Could not approve the institution account.",e);}
    }

    @PostMapping("/institution-users/{userId}/reject")
    public ResponseEntity<?> rejectInstitutionUser(@PathVariable long userId,@RequestBody(required=false) Map<String,String> body,HttpSession session) {
        User actor=currentUser(session);
        if(!isInstitutionAdmin(actor))return denied();
        String reason=body==null?"":Objects.toString(body.get("reason"),"").trim();
        if(userId<1||reason.isBlank()||reason.length()>1000)return ResponseEntity.badRequest().body(Map.of("error","A valid user and a rejection reason of up to 1,000 characters are required."));
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("UPDATE users SET is_active=FALSE,approval_rejection_reason=?,approval_reviewed_at=CURRENT_TIMESTAMP,approval_reviewed_by=? WHERE id=? AND institution_id=? AND role IN ('RESEARCHER_STUDENT','LAB_TECHNICIAN') AND is_approved=FALSE AND is_active=TRUE RETURNING id,name,email,role")){
            p.setString(1,reason);p.setLong(2,actor.id());p.setLong(3,userId);p.setLong(4,actor.institutionId());
            try(ResultSet rs=p.executeQuery()){
                if(!rs.next())return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error","No pending researcher or Lab Technician account was found in your institution."));
                return ResponseEntity.ok(Map.of("status","REJECTED","userId",rs.getLong(1),"name",rs.getString(2),"email",rs.getString(3),"role",rs.getString(4)));
            }
        }catch(SQLException e){throw new IllegalStateException("Could not reject the institution account.",e);}
    }

    @PutMapping("/instruments/{equipmentId}/owner")
    public ResponseEntity<?> setEquipmentOwner(@PathVariable long equipmentId,@RequestBody(required=false) EquipmentOwnerBody body,HttpSession session) {
        if(!isSystemAdmin(session))return denied();
        if(body==null||body.getInstitutionId()==null||body.getInstitutionId()<1)return ResponseEntity.badRequest().body(Map.of("error","A valid owner institutionId is required."));
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("UPDATE instruments SET owner_institution_id=?,is_shareable=? WHERE id=? RETURNING id,owner_institution_id,is_shareable")){
            p.setLong(1,body.getInstitutionId());p.setBoolean(2,body.isShareable());p.setLong(3,equipmentId);try(ResultSet rs=p.executeQuery()){if(!rs.next())return ResponseEntity.notFound().build();return ResponseEntity.ok(Map.of("equipmentId",rs.getLong(1),"ownerInstitutionId",rs.getLong(2),"shareable",rs.getBoolean(3)));}
        }catch(SQLException e){if("23503".equals(e.getSQLState()))return ResponseEntity.badRequest().body(Map.of("error","Institution not found."));throw new IllegalStateException("Could not assign equipment owner.",e);}
    }

    @GetMapping("/departments")
    public ResponseEntity<?> departments(HttpSession session) {
        User actor=currentUser(session); boolean system=isSystemAdmin(session);
        if(!system&&!isInstitutionManager(actor))return denied();
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("SELECT d.id,d.institution_id,d.name,d.code,d.is_active,d.head_user_id FROM departments d WHERE (? OR d.institution_id=?) ORDER BY d.name")){
            p.setBoolean(1,system);p.setLong(2,system?0:actor.institutionId());try(ResultSet rs=p.executeQuery()){java.util.List<Map<String,Object>> items=new java.util.ArrayList<>();while(rs.next()){Map<String,Object> row=new java.util.LinkedHashMap<>();row.put("id",rs.getLong(1));row.put("institutionId",rs.getLong(2));row.put("name",rs.getString(3));row.put("code",rs.getString(4));row.put("active",rs.getBoolean(5));row.put("headUserId",rs.getObject(6));items.add(row);}return ResponseEntity.ok(Map.of("items",items));}
        }catch(SQLException e){throw new IllegalStateException("Could not load departments.",e);}
    }

    @PostMapping("/departments")
    public ResponseEntity<?> createDepartment(@RequestBody(required=false) DepartmentBody body,HttpSession session){
        User actor=currentUser(session);boolean system=isSystemAdmin(session);if(!system&&!isInstitutionAdmin(actor))return denied();
        if(body==null||body.getName()==null||body.getCode()==null||body.getName().trim().length()<2||body.getCode().trim().isBlank())return ResponseEntity.badRequest().body(Map.of("error","Department name and code are required."));
        Long institutionId=system?body.getInstitutionId():actor.institutionId();if(institutionId==null)return ResponseEntity.badRequest().body(Map.of("error","Select an institution."));
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("INSERT INTO departments(institution_id,name,code) VALUES(?,?,?) RETURNING id,institution_id,name,code,is_active")){
            p.setLong(1,institutionId);p.setString(2,body.getName().trim());p.setString(3,body.getCode().trim().toUpperCase(Locale.ROOT));try(ResultSet rs=p.executeQuery()){rs.next();return ResponseEntity.status(201).body(Map.of("id",rs.getLong(1),"institutionId",rs.getLong(2),"name",rs.getString(3),"code",rs.getString(4),"active",rs.getBoolean(5)));}
        }catch(SQLException e){if("23505".equals(e.getSQLState()))return ResponseEntity.status(409).body(Map.of("error","That department code already exists at this institution."));throw new IllegalStateException("Could not create department.",e);}
    }

    @PostMapping("/users/{userId}/deactivate")
    public ResponseEntity<?> deactivate(@PathVariable long userId,@RequestBody(required=false) Map<String,String> body,HttpSession session){
        User actor=currentUser(session);boolean system=isSystemAdmin(session);if(!system&&!isInstitutionAdmin(actor))return denied();
        try(Connection c=database.open()) {c.setAutoCommit(false);try(PreparedStatement user=c.prepareStatement("UPDATE users SET is_active=FALSE WHERE id=? AND (? OR institution_id=?) AND id<>? AND (? OR role NOT IN ('INSTITUTION_ADMIN','SYSTEM_ADMIN')) AND role<>'SYSTEM_ADMIN' RETURNING id")){user.setLong(1,userId);user.setBoolean(2,system);user.setLong(3,system?0:actor.institutionId());user.setLong(4,system?0:actor.id());user.setBoolean(5,system);try(ResultSet rs=user.executeQuery()){if(!rs.next()){c.rollback();return ResponseEntity.notFound().build();}}
            List<Map.Entry<Long,String>> upcoming=new java.util.ArrayList<>();try(PreparedStatement query=c.prepareStatement("SELECT id,status FROM bookings WHERE user_id=? AND status IN ('PENDING_APPROVAL','CONFIRMED') AND start_time>CURRENT_TIMESTAMP FOR UPDATE")){query.setLong(1,userId);try(ResultSet rs=query.executeQuery()){while(rs.next())upcoming.add(Map.entry(rs.getLong(1),rs.getString(2)));}}
            for(Map.Entry<Long,String> booking:upcoming){try(PreparedStatement cancel=c.prepareStatement("UPDATE bookings SET status='CANCELLED',cancelled_at=CURRENT_TIMESTAMP,cancellation_reason='User deactivated' WHERE id=?")){cancel.setLong(1,booking.getKey());cancel.executeUpdate();}try(PreparedStatement history=c.prepareStatement("INSERT INTO booking_history(booking_id,previous_status,new_status,changed_by,changed_by_name,remarks) VALUES(?,?,'CANCELLED',?,?, 'User deactivated')")){history.setLong(1,booking.getKey());history.setString(2,booking.getValue());if(actor==null)history.setNull(3,java.sql.Types.BIGINT);else history.setLong(3,actor.id());history.setString(4,actor==null?"System Administrator":actor.name());history.executeUpdate();}}
            c.commit();return ResponseEntity.noContent().build();}catch(SQLException e){c.rollback();throw e;}}
        catch(SQLException e){throw new IllegalStateException("Could not deactivate account.",e);}
    }

    private boolean isSystemAdmin(HttpSession session){return Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin"));}
    private User currentUser(HttpSession session){return session.getAttribute("authenticatedUser") instanceof User u?u:null;}
    private boolean isInstitutionAdmin(User user){return user!=null&&"INSTITUTION_ADMIN".equals(user.role())&&user.institutionId()!=null;}
    private boolean isInstitutionManager(User user){return user!=null&&Set.of("INSTITUTION_ADMIN","LAB_MANAGER").contains(user.role())&&user.institutionId()!=null;}
    private ResponseEntity<Map<String,String>> denied(){return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error","System Administrator access is required."));}

    public static class InstitutionBody { private String name; public InstitutionBody(){} public String getName(){return name;} public void setName(String value){name=value;} }
    public static class AffiliationBody { private Long institutionId; private Long departmentId; private String role; public AffiliationBody(){} public Long getInstitutionId(){return institutionId;} public void setInstitutionId(Long v){institutionId=v;} public Long getDepartmentId(){return departmentId;} public void setDepartmentId(Long v){departmentId=v;} public String getRole(){return role;} public void setRole(String v){role=v;} }
    public static class EquipmentOwnerBody { private Long institutionId; private boolean shareable; public EquipmentOwnerBody(){} public Long getInstitutionId(){return institutionId;} public void setInstitutionId(Long v){institutionId=v;} public boolean isShareable(){return shareable;} public void setShareable(boolean v){shareable=v;} }
    public static class DepartmentBody {private Long institutionId;private String name;private String code;public DepartmentBody(){}public Long getInstitutionId(){return institutionId;}public void setInstitutionId(Long v){institutionId=v;}public String getName(){return name;}public void setName(String v){name=v;}public String getCode(){return code;}public void setCode(String v){code=v;}}
}
