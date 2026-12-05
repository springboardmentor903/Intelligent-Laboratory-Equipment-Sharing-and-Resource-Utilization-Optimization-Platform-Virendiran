package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {
    private final DashboardService dashboards;
    private final PostgresDatabase database;
    private final TechnicianTaskService technicianTasks;
    public DashboardController(DashboardService dashboards,PostgresDatabase database,TechnicianTaskService technicianTasks){this.dashboards=dashboards;this.database=database;this.technicianTasks=technicianTasks;}
    private User user(HttpSession s){return s.getAttribute("authenticatedUser") instanceof User u?u:null;}
    private boolean system(HttpSession s){return Boolean.TRUE.equals(s.getAttribute("authenticatedAdmin"));}
    @GetMapping("/researcher") public ResponseEntity<?> researcher(HttpSession s){return ResponseEntity.ok(dashboards.researcher(user(s)));}
    @GetMapping("/technician") public ResponseEntity<?> technician(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="100") int size,HttpSession s){return ResponseEntity.ok(technicianTasks.myTasks(user(s),system(s),null,null,null,page,size));}
    @GetMapping("/manager") public ResponseEntity<?> manager(@RequestParam(required=false) Long departmentId,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,HttpSession s){return ResponseEntity.ok(dashboards.manager(user(s),departmentId,from,to));}
    @GetMapping("/institution") public ResponseEntity<?> institution(@RequestParam(required=false) Long institutionId,HttpSession s){return ResponseEntity.ok(dashboards.institution(user(s),system(s),institutionId));}
    @GetMapping("/institution/procurement") public ResponseEntity<?> procurement(@RequestParam(required=false) Long institutionId,HttpSession s){return ResponseEntity.ok(dashboards.procurement(user(s),system(s),institutionId));}
    @GetMapping("/institution/lifecycle") public ResponseEntity<?> lifecycle(@RequestParam(required=false) Long institutionId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="name") String sort,@RequestParam(defaultValue="asc") String direction,HttpSession s){return ResponseEntity.ok(dashboards.lifecycle(user(s),system(s),institutionId,page,size,sort,direction));}
    @GetMapping("/institution/system") public ResponseEntity<?> systemOverview(@RequestParam(required=false) Long institutionId,HttpSession s){return ResponseEntity.ok(dashboards.system(user(s),system(s),institutionId));}

    @PostMapping("/institution/department-heads/{userId}/approve") public ResponseEntity<?> approveHead(@PathVariable long userId,@RequestParam(required=false) Long institutionId,HttpSession s){return approveOrReject(userId,institutionId,true,null,s);}
    @PostMapping("/institution/department-heads/{userId}/reject") public ResponseEntity<?> rejectHead(@PathVariable long userId,@RequestParam(required=false) Long institutionId,@RequestBody(required=false) Map<String,String> body,HttpSession s){return approveOrReject(userId,institutionId,false,body==null?null:body.get("reason"),s);}
    private ResponseEntity<?> approveOrReject(long userId,Long requestedInstitution,boolean approve,String reason,HttpSession session){
        User actor=user(session);boolean sys=system(session);long institution;
        if(sys)throw new BookingService.BookingException(403,"System Administrator dashboard access is read-only.");
        if(actor==null)throw new BookingService.BookingException(401,"Sign in first.");if(!"INSTITUTION_ADMIN".equals(actor.role())||actor.institutionId()==null)throw new BookingService.BookingException(403,"Institution Administrator access is required.");institution=actor.institutionId();if(requestedInstitution!=null&&!requestedInstitution.equals(institution))throw new BookingService.BookingException(403,"You can only manage users in your institution.");
        if(userId<1)throw new BookingService.BookingException(400,"A valid user id is required.");if(!approve&&(reason==null||reason.isBlank()||reason.length()>1000))throw new BookingService.BookingException(400,"Enter a rejection reason of up to 1,000 characters.");
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("UPDATE users SET is_approved=?,is_active=CASE WHEN ? THEN is_active ELSE FALSE END,approval_rejection_reason=CASE WHEN ? THEN NULL ELSE ? END,approval_reviewed_at=CURRENT_TIMESTAMP,approval_reviewed_by=? WHERE id=? AND institution_id=? AND role='DEPARTMENT_HEAD' AND is_active=TRUE AND is_approved=FALSE RETURNING id,name,email")){
            p.setBoolean(1,approve);p.setBoolean(2,approve);p.setBoolean(3,approve);p.setString(4,reason);p.setLong(5,actor.id());p.setLong(6,userId);p.setLong(7,institution);try(ResultSet r=p.executeQuery()){if(!r.next())throw new BookingService.BookingException(404,"Pending Department Head account not found.");return ResponseEntity.ok(Map.of("id",r.getLong(1),"name",r.getString(2),"email",r.getString(3),"status",approve?"APPROVED":"REJECTED","reason",reason==null?"":reason));}
        }catch(SQLException e){throw new IllegalStateException("Could not update Department Head approval.",e);}
    }
}
