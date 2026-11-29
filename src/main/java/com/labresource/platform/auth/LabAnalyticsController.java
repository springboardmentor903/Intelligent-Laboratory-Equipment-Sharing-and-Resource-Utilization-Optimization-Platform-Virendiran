package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/analytics")
public class LabAnalyticsController {
    private final UtilizationAnalyticsService analytics;
    public LabAnalyticsController(UtilizationAnalyticsService analytics){this.analytics=analytics;}

    @GetMapping("/utilization/options")
    public ResponseEntity<?> options(HttpSession session){return ResponseEntity.ok(analytics.options(user(session),system(session)));}

    @GetMapping("/utilization/summary")
    public ResponseEntity<?> summary(@RequestParam String scopeType,@RequestParam Long scopeId,@RequestParam(required=false) String period,@RequestParam(required=false) String from,@RequestParam(required=false) String to,HttpSession session){return ResponseEntity.ok(analytics.summary(scopeType,scopeId,period,from,to,user(session),system(session)));}

    @GetMapping("/utilization/benchmark")
    public ResponseEntity<?> benchmark(@RequestParam String scopeType,@RequestParam Long scopeId,@RequestParam(required=false) String period,@RequestParam(required=false) String from,@RequestParam(required=false) String to,HttpSession session){return ResponseEntity.ok(analytics.benchmark(scopeType,scopeId,period,from,to,user(session),system(session)));}

    @GetMapping("/utilization/heatmap")
    public ResponseEntity<?> heatmap(@RequestParam String scopeType,@RequestParam Long scopeId,@RequestParam(required=false) String period,@RequestParam(required=false) String from,@RequestParam(required=false) String to,HttpSession session){return ResponseEntity.ok(analytics.heatmap(scopeType,scopeId,period,from,to,user(session),system(session)));}

    @GetMapping("/utilization/peaks")
    public ResponseEntity<?> peaks(@RequestParam String scopeType,@RequestParam Long scopeId,@RequestParam(required=false) String period,@RequestParam(required=false) String from,@RequestParam(required=false) String to,HttpSession session){return ResponseEntity.ok(analytics.peaks(scopeType,scopeId,period,from,to,user(session),system(session)));}

    @GetMapping("/utilization/idle")
    public ResponseEntity<?> idle(@RequestParam String scopeType,@RequestParam Long scopeId,@RequestParam(required=false) String period,@RequestParam(required=false) String from,@RequestParam(required=false) String to,HttpSession session){return ResponseEntity.ok(analytics.idle(scopeType,scopeId,period,from,to,user(session),system(session)));}

    @GetMapping("/utilization/idle-alerts")
    public ResponseEntity<?> idleAlerts(@RequestParam String scopeType,@RequestParam Long scopeId,HttpSession session){return ResponseEntity.ok(analytics.idleAlerts(scopeType,scopeId,user(session),system(session)));}

    @GetMapping("/utilization/demand")
    public ResponseEntity<?> demand(@RequestParam String scopeType,@RequestParam Long scopeId,@RequestParam(required=false) String period,@RequestParam(required=false) String from,@RequestParam(required=false) String to,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="10") int size,@RequestParam(defaultValue="bookingRate") String sort,@RequestParam(defaultValue="desc") String direction,@RequestParam(defaultValue="false") boolean highDemandOnly,HttpSession session){return ResponseEntity.ok(analytics.demand(scopeType,scopeId,period,from,to,user(session),system(session),page,size,sort,direction,highDemandOnly));}

    @GetMapping("/equipment/{id}/operating-hours")
    public ResponseEntity<?> operatingHours(@PathVariable long id,HttpSession session){return ResponseEntity.ok(analytics.operatingHours(id,user(session),system(session)));}

    @PutMapping("/equipment/{id}/operating-hours")
    public ResponseEntity<?> updateOperatingHours(@PathVariable long id,@RequestBody(required=false) HoursBody body,HttpSession session){if(!system(session)&&!manager(user(session)))throw new BookingService.BookingException(user(session)==null?401:403,"Only System Administrators, Institution Administrators and Lab Managers can update equipment operating hours.");return ResponseEntity.ok(analytics.updateOperatingHours(id,body==null?List.of():body.days(),user(session),system(session)));}

    @PutMapping("/equipment/{id}/utilization-target")
    public ResponseEntity<?> updateTarget(@PathVariable long id,@RequestBody(required=false) TargetBody body,HttpSession session){if(!system(session)&&!manager(user(session)))throw new BookingService.BookingException(user(session)==null?401:403,"Only System Administrators, Institution Administrators and Lab Managers can update utilization targets.");return ResponseEntity.ok(analytics.updateTarget(id,body==null?null:body.targetPercent(),user(session),system(session)));}

    // Kept for the earlier monitoring page while it transitions to explicit scope filters.
    @GetMapping("/utilization")
    public ResponseEntity<?> legacyUtilization(@RequestParam(required=false) Long institutionId,@RequestParam(required=false) String from,@RequestParam(required=false) String to,HttpSession session){User actor=user(session);boolean sys=system(session);String type;Long id;if(sys){type="INSTITUTION";id=institutionId;}else if(actor!=null&&"DEPARTMENT_HEAD".equals(actor.role())){type="DEPARTMENT";id=actorDepartment(actor);}else{type="INSTITUTION";id=actor==null?null:actor.institutionId();}return ResponseEntity.ok(analytics.summary(type,id,"CUSTOM",from,to,actor,sys));}

    private Long actorDepartment(User actor){return analytics.departmentForUser(actor.id());}
    private User user(HttpSession session){return session.getAttribute("authenticatedUser") instanceof User u?u:null;}
    private boolean system(HttpSession session){return Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin"));}
    private boolean manager(User user){return user!=null&&user.institutionId()!=null&&Set.of("INSTITUTION_ADMIN","LAB_MANAGER").contains(user.role());}
    public record HoursBody(List<UtilizationAnalyticsService.DayHours> days){}
    public record TargetBody(Double targetPercent){}
}
