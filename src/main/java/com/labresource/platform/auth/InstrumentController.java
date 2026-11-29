package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

@RestController
@RequestMapping("/api/instruments")
public class InstrumentController {
    private final InstrumentRepository instruments;
    private final PostgresDatabase database;
    private final EquipmentStatusBroadcaster broadcaster;

    public InstrumentController(InstrumentRepository instruments,PostgresDatabase database,EquipmentStatusBroadcaster broadcaster) { this.instruments = instruments;this.database=database;this.broadcaster=broadcaster; }

    @GetMapping
    public ResponseEntity<List<Instrument>> list(HttpSession session) {
        if (!(session.getAttribute("authenticatedUser") instanceof User)
            && !Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin"))) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(instruments.findAll());
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody(required=false) EquipmentBody body,HttpSession session){
        User actor=current(session);if(!Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin"))&&(actor==null||!"INSTITUTION_ADMIN".equals(actor.role())||actor.institutionId()==null))return denied(actor,session);
        if(body==null||blank(body.name())||blank(body.category())||blank(body.location()))return ResponseEntity.badRequest().body(Map.of("error","Name, category and location are required."));
        Long owner=Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin"))?body.ownerInstitutionId():actor.institutionId();if(owner==null)return ResponseEntity.badRequest().body(Map.of("error","Select the owning institution."));
        if(body.departmentId()!=null)try(Connection c=database.open();PreparedStatement check=c.prepareStatement("SELECT 1 FROM departments WHERE id=? AND institution_id=? AND is_active=TRUE")){check.setLong(1,body.departmentId());check.setLong(2,owner);try(ResultSet rs=check.executeQuery()){if(!rs.next())return ResponseEntity.badRequest().body(Map.of("error","Select an active department at the equipment's owning institution."));}}catch(SQLException e){throw new IllegalStateException("Could not validate equipment department.",e);}
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("INSERT INTO instruments(name,category,location,status,description,asset_tag,owner_institution_id,is_shareable,requires_approval,department_id,manufacturer,model,serial_number,hourly_cost,specifications,purchase_date,purchase_cost) VALUES(?,?,?,?,?,COALESCE(NULLIF(?,''),'LAB-'||LPAD(nextval('instruments_id_seq')::text,5,'0')),?,?,?, ?,?,?,?,?,?,?,?) RETURNING id")){
            p.setString(1,body.name().trim());p.setString(2,body.category().trim());p.setString(3,body.location().trim());p.setString(4,"AVAILABLE");p.setString(5,body.description()==null?"":body.description().trim());p.setString(6,body.assetTag());p.setLong(7,owner);p.setBoolean(8,body.shareable());p.setBoolean(9,body.requiresApproval());if(body.departmentId()==null)p.setNull(10,java.sql.Types.BIGINT);else p.setLong(10,body.departmentId());p.setString(11,body.manufacturer());p.setString(12,body.model());p.setString(13,body.serialNumber());p.setBigDecimal(14,body.hourlyCost()==null?java.math.BigDecimal.ZERO:body.hourlyCost());p.setString(15,body.specifications());p.setObject(16,body.purchaseDate());p.setBigDecimal(17,body.purchaseCost());try(ResultSet rs=p.executeQuery()){rs.next();return ResponseEntity.status(201).body(Map.of("id",rs.getLong(1),"message","Equipment created."));}
        }catch(SQLException e){if("23505".equals(e.getSQLState()))return ResponseEntity.status(409).body(Map.of("error","Equipment name or asset tag already exists."));if("23503".equals(e.getSQLState()))return ResponseEntity.badRequest().body(Map.of("error","Department or institution does not exist."));throw new IllegalStateException("Could not create equipment.",e);}
    }

    @org.springframework.web.bind.annotation.PatchMapping("/{id}/details")
    public ResponseEntity<?> updateDetails(@PathVariable long id,@RequestBody(required=false) EquipmentDetails body,HttpSession session){User actor=current(session);if(!manager(actor,session))return denied(actor,session);if(body==null)return ResponseEntity.badRequest().body(Map.of("error","Equipment details are required."));try(Connection c=database.open();PreparedStatement p=c.prepareStatement("UPDATE instruments SET name=COALESCE(NULLIF(?,''),name),category=COALESCE(NULLIF(?,''),category),location=COALESCE(NULLIF(?,''),location),description=COALESCE(?,description),specifications=COALESCE(?,specifications) WHERE id=? AND (? OR owner_institution_id=?) AND status<>'RETIRED' RETURNING id")){p.setString(1,body.name());p.setString(2,body.category());p.setString(3,body.location());p.setString(4,body.description());p.setString(5,body.specifications());p.setLong(6,id);p.setBoolean(7,Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin")));p.setLong(8,actor==null?0:actor.institutionId());try(ResultSet rs=p.executeQuery()){return rs.next()?ResponseEntity.ok(Map.of("id",id,"message","Equipment updated.")):ResponseEntity.notFound().build();}}catch(SQLException e){if("23505".equals(e.getSQLState()))return ResponseEntity.status(409).body(Map.of("error","Equipment name already exists."));throw new IllegalStateException("Could not update equipment details.",e);}}

    @PutMapping("/{id}/status")
    public ResponseEntity<?> status(@PathVariable long id,@RequestBody(required=false) Map<String,String> body,HttpSession session){
        User actor=current(session);if(!manager(actor,session))return denied(actor,session);String next=body==null?"":body.getOrDefault("status","").trim().toUpperCase(java.util.Locale.ROOT);
        if(!java.util.Set.of("AVAILABLE","UNDER_MAINTENANCE","OUT_OF_SERVICE","RETIRED").contains(next))return ResponseEntity.badRequest().body(Map.of("error","Choose a valid equipment status."));
        Map<String,Object> changed;
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("UPDATE instruments SET status=? WHERE id=? AND (? OR owner_institution_id=?) AND (status<>'RETIRED' OR ?='RETIRED') AND (?<>'AVAILABLE' OR NOT EXISTS (SELECT 1 FROM usage_logs ul WHERE ul.instrument_id=instruments.id AND ul.actual_end_time IS NULL)) RETURNING id,status")){
            p.setString(1,next);p.setLong(2,id);p.setBoolean(3,Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin")));p.setLong(4,actor==null?0:actor.institutionId());p.setString(5,next);p.setString(6,next);
            try(ResultSet rs=p.executeQuery()){if(!rs.next())return ResponseEntity.notFound().build();changed=Map.of("id",rs.getLong(1),"status",rs.getString(2));}
        }catch(SQLException e){throw new IllegalStateException("Could not change equipment status.",e);}
        broadcaster.publish(id);
        return ResponseEntity.ok(changed);
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable long id,@RequestBody(required=false) EquipmentBody body,HttpSession session){
        User actor=current(session);if(!manager(actor,session))return denied(actor,session);if(body==null)return ResponseEntity.badRequest().body(Map.of("error","Equipment details are required."));
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("UPDATE instruments SET name=?,category=?,location=?,description=?,is_shareable=?,requires_approval=?,department_id=?,manufacturer=?,model=?,serial_number=?,hourly_cost=?,purchase_date=COALESCE(?,purchase_date),purchase_cost=COALESCE(?,purchase_cost) WHERE id=? AND (? OR owner_institution_id=?) AND status<>'RETIRED' RETURNING id")){p.setString(1,body.name());p.setString(2,body.category());p.setString(3,body.location());p.setString(4,body.description()==null?"":body.description());p.setBoolean(5,body.shareable());p.setBoolean(6,body.requiresApproval());if(body.departmentId()==null)p.setNull(7,java.sql.Types.BIGINT);else p.setLong(7,body.departmentId());p.setString(8,body.manufacturer());p.setString(9,body.model());p.setString(10,body.serialNumber());p.setBigDecimal(11,body.hourlyCost()==null?java.math.BigDecimal.ZERO:body.hourlyCost());p.setObject(12,body.purchaseDate());p.setBigDecimal(13,body.purchaseCost());p.setLong(14,id);p.setBoolean(15,Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin")));p.setLong(16,actor==null?0:actor.institutionId());try(ResultSet rs=p.executeQuery()){return rs.next()?ResponseEntity.ok(Map.of("id",id,"message","Equipment updated.")):ResponseEntity.notFound().build();}}catch(SQLException e){throw new IllegalStateException("Could not update equipment.",e);}
    }

    private User current(HttpSession s){return s.getAttribute("authenticatedUser") instanceof User u?u:null;}
    private boolean manager(User u,HttpSession s){return Boolean.TRUE.equals(s.getAttribute("authenticatedAdmin"))||(u!=null&&java.util.Set.of("INSTITUTION_ADMIN","LAB_MANAGER").contains(u.role())&&u.institutionId()!=null);}
    private ResponseEntity<Map<String,String>> denied(User u,HttpSession s){return ResponseEntity.status(u==null&&!Boolean.TRUE.equals(s.getAttribute("authenticatedAdmin"))?401:403).body(Map.of("error","Institution equipment manager access is required."));}
    private boolean blank(String s){return s==null||s.isBlank();}
    public record EquipmentBody(String name,String category,String location,String description,String assetTag,Long ownerInstitutionId,Long departmentId,boolean shareable,boolean requiresApproval,String manufacturer,String model,String serialNumber,java.math.BigDecimal hourlyCost,String specifications,java.time.LocalDate purchaseDate,java.math.BigDecimal purchaseCost){}
    public record EquipmentDetails(String name,String category,String location,String description,String specifications){}
}
