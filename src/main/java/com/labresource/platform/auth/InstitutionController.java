package com.labresource.platform.auth;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/institutions")
public class InstitutionController {
    private final UserRepository users;
    private final PostgresDatabase database;
    public InstitutionController(UserRepository users,PostgresDatabase database) { this.users=users;this.database=database; }
    @GetMapping public List<Institution> list() { return users.findInstitutions(); }
    @GetMapping("/{institutionId}/departments") public List<java.util.Map<String,Object>> departments(@org.springframework.web.bind.annotation.PathVariable long institutionId){try(java.sql.Connection c=database.open();java.sql.PreparedStatement p=c.prepareStatement("SELECT id,name,code FROM departments WHERE institution_id=? AND is_active=TRUE ORDER BY name")){p.setLong(1,institutionId);try(java.sql.ResultSet r=p.executeQuery()){List<java.util.Map<String,Object>> items=new java.util.ArrayList<>();while(r.next())items.add(java.util.Map.of("id",r.getLong(1),"name",r.getString(2),"code",r.getString(3)));return items;}}catch(java.sql.SQLException e){throw new IllegalStateException("Could not load institution departments.",e);} }
}
