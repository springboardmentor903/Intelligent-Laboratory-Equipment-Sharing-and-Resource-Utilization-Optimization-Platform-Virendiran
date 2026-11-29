package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.util.*;

@RestController
@RequestMapping("/api/auth/profile")
public class ProfileController {
    private final PostgresDatabase database;
    public ProfileController(PostgresDatabase database){this.database=database;}
    private User user(HttpSession s){return s.getAttribute("authenticatedUser") instanceof User u?u:null;}
    public record PhoneRequest(String phone){}
    @GetMapping public ResponseEntity<?> get(HttpSession s){User u=user(s);if(u==null)return ResponseEntity.status(401).body(Map.of("error","Sign in first."));try(Connection c=database.open();PreparedStatement p=c.prepareStatement("SELECT name,email,phone FROM users WHERE id=? AND is_active=TRUE")){p.setLong(1,u.id());try(ResultSet r=p.executeQuery()){if(!r.next())return ResponseEntity.status(404).body(Map.of("error","Profile not found."));Map<String,Object> out=new LinkedHashMap<>();out.put("name",r.getString(1));out.put("email",r.getString(2));out.put("phone",r.getString(3));return ResponseEntity.ok(out);}}catch(SQLException e){throw new IllegalStateException("Could not load profile.",e);}}
    @PutMapping public ResponseEntity<?> phone(@RequestBody(required=false) PhoneRequest body,HttpSession s){User u=user(s);if(u==null)return ResponseEntity.status(401).body(Map.of("error","Sign in first."));String phone=body==null||body.phone()==null?null:body.phone().trim();if(phone!=null&&(phone.length()>40||!phone.matches("\\+?[0-9 ()-]{7,40}")))return ResponseEntity.badRequest().body(Map.of("error","Enter a valid phone number or leave it blank."));try(Connection c=database.open()){c.setAutoCommit(false);try(PreparedStatement p=c.prepareStatement("UPDATE users SET phone=? WHERE id=?")){p.setString(1,phone==null||phone.isBlank()?null:phone);p.setLong(2,u.id());p.executeUpdate();}if(phone==null||phone.isBlank())try(PreparedStatement p=c.prepareStatement("UPDATE notification_preferences SET sms_enabled=FALSE WHERE user_id=?")){p.setLong(1,u.id());p.executeUpdate();}c.commit();return ResponseEntity.ok(Map.of("saved",true));}catch(SQLException e){throw new IllegalStateException("Could not update profile phone number.",e);}}
}
