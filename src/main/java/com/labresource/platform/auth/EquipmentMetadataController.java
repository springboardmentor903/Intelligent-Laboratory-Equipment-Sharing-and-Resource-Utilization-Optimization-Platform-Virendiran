package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.sql.*;
import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/equipment/{equipmentId}")
public class EquipmentMetadataController {
    private final PostgresDatabase database;
    private final WaitlistService waitlist;
    private final SharingService sharing;
    public EquipmentMetadataController(PostgresDatabase database,WaitlistService waitlist,SharingService sharing){this.database=database;this.waitlist=waitlist;this.sharing=sharing;}

    @GetMapping("/metadata")
    public ResponseEntity<?> metadata(@PathVariable long equipmentId,HttpSession session){if(!signedIn(session))return unauthorized();try(Connection c=database.open()){
        if(!exists(c,equipmentId))return ResponseEntity.notFound().build();Map<String,Object> result=new LinkedHashMap<>();result.put("tags",strings(c,"SELECT tag FROM instrument_tags WHERE instrument_id=? ORDER BY tag",equipmentId));result.put("documents",rows(c,"SELECT id,title,url,document_type AS type,created_at FROM instrument_documents WHERE instrument_id=? ORDER BY created_at DESC",equipmentId));result.put("calibrations",rows(c,"SELECT id,calibrated_at,due_date,performed_by,notes,CASE WHEN due_date<CURRENT_DATE THEN 'EXPIRED' WHEN due_date<=CURRENT_DATE+30 THEN 'DUE_SOON' ELSE 'CURRENT' END AS status FROM calibration_records WHERE instrument_id=? ORDER BY due_date DESC",equipmentId));return ResponseEntity.ok(result);
    }catch(SQLException e){throw new IllegalStateException("Could not load equipment metadata.",e);}}

    @PutMapping("/tags")
    public ResponseEntity<?> tags(@PathVariable long equipmentId,@RequestBody(required=false) TagsBody body,HttpSession session){if(!canManage(session,equipmentId))return denied(session);if(body==null||body.tags()==null||body.tags().size()>30)return ResponseEntity.badRequest().body(Map.of("error","Provide at most 30 equipment tags."));List<String> values=new ArrayList<>();for(String raw:body.tags()){if(raw==null)continue;String value=raw.trim();if(value.isBlank())continue;if(value.length()>60)value=value.substring(0,60);if(!values.contains(value))values.add(value);}try(Connection c=database.open()){c.setAutoCommit(false);try(PreparedStatement d=c.prepareStatement("DELETE FROM instrument_tags WHERE instrument_id=?")){d.setLong(1,equipmentId);d.executeUpdate();}try(PreparedStatement p=c.prepareStatement("INSERT INTO instrument_tags(instrument_id,tag) VALUES(?,?)")){for(String tag:values){p.setLong(1,equipmentId);p.setString(2,tag);p.addBatch();}p.executeBatch();}c.commit();return ResponseEntity.ok(Map.of("tags",values));}catch(SQLException e){throw new IllegalStateException("Could not update equipment tags.",e);}}

    @PostMapping("/documents")
    public ResponseEntity<?> addDocument(@PathVariable long equipmentId,@RequestBody(required=false) DocumentBody body,HttpSession session){if(!canManage(session,equipmentId))return denied(session);if(body==null||blank(body.title())||blank(body.url())||body.url().length()>1000)return ResponseEntity.badRequest().body(Map.of("error","Document title and URL are required."));String type=body.type()==null?"OTHER":body.type().trim().toUpperCase(Locale.ROOT);if(!Set.of("MANUAL","SPECIFICATION","CERTIFICATE","OTHER").contains(type))return ResponseEntity.badRequest().body(Map.of("error","Choose MANUAL, SPECIFICATION, CERTIFICATE or OTHER."));try(Connection c=database.open();PreparedStatement p=c.prepareStatement("INSERT INTO instrument_documents(instrument_id,title,url,document_type) VALUES(?,?,?,?) RETURNING id")){p.setLong(1,equipmentId);p.setString(2,body.title().trim());p.setString(3,body.url().trim());p.setString(4,type);try(ResultSet rs=p.executeQuery()){rs.next();return ResponseEntity.status(201).body(Map.of("id",rs.getLong(1)));}}catch(SQLException e){throw new IllegalStateException("Could not save equipment document metadata.",e);}}

    @PostMapping("/calibrations")
    public ResponseEntity<?> addCalibration(@PathVariable long equipmentId,@RequestBody(required=false) CalibrationBody body,HttpSession session){if(!canManage(session,equipmentId))return denied(session);if(body==null||body.calibratedAt()==null||body.dueDate()==null||body.dueDate().isBefore(body.calibratedAt()))return ResponseEntity.badRequest().body(Map.of("error","Calibration dates are invalid."));try(Connection c=database.open();PreparedStatement p=c.prepareStatement("INSERT INTO calibration_records(instrument_id,calibrated_at,due_date,performed_by,notes) VALUES(?,?,?,?,?) RETURNING id")){p.setLong(1,equipmentId);p.setObject(2,body.calibratedAt());p.setObject(3,body.dueDate());p.setString(4,body.performedBy());p.setString(5,body.notes());try(ResultSet rs=p.executeQuery()){rs.next();return ResponseEntity.status(201).body(Map.of("id",rs.getLong(1)));}}catch(SQLException e){throw new IllegalStateException("Could not add calibration record.",e);}}

    @PostMapping("/waitlist")
    public ResponseEntity<?> joinWaitlist(@PathVariable long equipmentId,@RequestBody(required=false) WaitlistBody body,HttpSession session){User user=current(session);if(user==null)return unauthorized();if(body==null)return ResponseEntity.badRequest().body(Map.of("error","Requested startTime and endTime are required."));return ResponseEntity.status(201).body(waitlist.join(user,equipmentId,body.startTime()==null?null:body.startTime().toString(),body.endTime()==null?null:body.endTime().toString(),sharing));}

    private List<String> strings(Connection c,String sql,long id)throws SQLException{List<String> list=new ArrayList<>();try(PreparedStatement p=c.prepareStatement(sql)){p.setLong(1,id);try(ResultSet r=p.executeQuery()){while(r.next())list.add(r.getString(1));}}return list;}
    private List<Map<String,Object>> rows(Connection c,String sql,long id)throws SQLException{List<Map<String,Object>> list=new ArrayList<>();try(PreparedStatement p=c.prepareStatement(sql)){p.setLong(1,id);try(ResultSet r=p.executeQuery()){ResultSetMetaData md=r.getMetaData();while(r.next()){Map<String,Object> row=new LinkedHashMap<>();for(int i=1;i<=md.getColumnCount();i++)row.put(md.getColumnLabel(i),r.getObject(i));list.add(row);}}}return list;}
    private boolean exists(Connection c,long id)throws SQLException{try(PreparedStatement p=c.prepareStatement("SELECT 1 FROM instruments WHERE id=?")){p.setLong(1,id);try(ResultSet r=p.executeQuery()){return r.next();}}}
    private boolean canManage(HttpSession s,long id){if(Boolean.TRUE.equals(s.getAttribute("authenticatedAdmin")))return true;User u=current(s);if(u==null||u.institutionId()==null||!Set.of("INSTITUTION_ADMIN","LAB_MANAGER").contains(u.role()))return false;try(Connection c=database.open();PreparedStatement p=c.prepareStatement("SELECT 1 FROM instruments WHERE id=? AND owner_institution_id=?")){p.setLong(1,id);p.setLong(2,u.institutionId());try(ResultSet r=p.executeQuery()){return r.next();}}catch(SQLException e){throw new IllegalStateException(e);}}
    private User current(HttpSession s){return s.getAttribute("authenticatedUser") instanceof User u?u:null;}private boolean signedIn(HttpSession s){return current(s)!=null||Boolean.TRUE.equals(s.getAttribute("authenticatedAdmin"));}private boolean blank(String s){return s==null||s.isBlank();}
    private ResponseEntity<?> denied(HttpSession s){return ResponseEntity.status(signedIn(s)?403:401).body(Map.of("error","Institution equipment manager access is required."));}private ResponseEntity<?> unauthorized(){return ResponseEntity.status(401).body(Map.of("error","Sign in first."));}
    public record TagsBody(List<String> tags){}public record DocumentBody(String title,String url,String type){}public record CalibrationBody(LocalDate calibratedAt,LocalDate dueDate,String performedBy,String notes){}public record WaitlistBody(java.time.OffsetDateTime startTime,java.time.OffsetDateTime endTime){}
}
