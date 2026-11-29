package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/bookings")
public class BookingWorkflowController {
    private final RecurringBookingService recurring;
    private final BookingService bookings;
    private final BookingSuggestionService suggestions;
    public BookingWorkflowController(RecurringBookingService recurring,BookingService bookings,BookingSuggestionService suggestions){this.recurring=recurring;this.bookings=bookings;this.suggestions=suggestions;}
    @PostMapping("/recurring/preview") public ResponseEntity<?> preview(@RequestBody RecurringBookingService.Request request,HttpSession session){User user=current(session);if(user==null)return unauthorized();return ResponseEntity.ok(recurring.preview(user,request));}
    @PostMapping("/recurring") public ResponseEntity<?> createSeries(@RequestBody RecurringBookingService.Request request,HttpSession session){User user=current(session);if(user==null)return unauthorized();return ResponseEntity.status(201).body(recurring.create(user,request));}
    @GetMapping("/suggestions") public ResponseEntity<?> suggestions(@RequestParam long equipmentId,@RequestParam String startTime,@RequestParam String endTime,HttpSession session){User user=current(session);return user==null?unauthorized():ResponseEntity.ok(suggestions.suggest(user,equipmentId,startTime,endTime));}
    @GetMapping("/recurring/{recurrenceId}") public ResponseEntity<?> series(@PathVariable String recurrenceId,HttpSession session){User user=current(session);return user==null?unauthorized():ResponseEntity.ok(bookings.seriesDetails(recurrenceId,user));}
    @PostMapping("/recurring/{recurrenceId}/approve") public ResponseEntity<?> approveSeries(@PathVariable String recurrenceId,HttpSession session){User user=current(session);boolean system=Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin"));if(!system&&!manager(user))return denied(user);return ResponseEntity.ok(bookings.decideSeries(recurrenceId,user,system,true,null));}
    @PostMapping("/recurring/{recurrenceId}/reject") public ResponseEntity<?> rejectSeries(@PathVariable String recurrenceId,@RequestBody(required=false) BookingRequests.Reason body,HttpSession session){User user=current(session);boolean system=Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin"));if(!system&&!manager(user))return denied(user);return ResponseEntity.ok(bookings.decideSeries(recurrenceId,user,system,false,body==null?null:body.reason()));}
    @PostMapping("/{id}/cancel-series") public ResponseEntity<?> cancelSeries(@PathVariable long id,HttpSession session){User user=current(session);return user==null?unauthorized():ResponseEntity.ok(bookings.cancelFutureSeries(id,user));}
    @GetMapping("/pending-approval") public ResponseEntity<?> approvals(@RequestParam(required=false) Long equipmentId,@RequestParam(required=false) String from,@RequestParam(required=false) String to,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession session){User user=current(session);boolean system=Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin"));if(!system&&(user==null||user.institutionId()==null||!Set.of("LAB_MANAGER","INSTITUTION_ADMIN").contains(user.role())))return user==null?unauthorized():ResponseEntity.status(403).body(Map.of("error","Manager access is required."));if(system)return ResponseEntity.ok(bookings.pendingApprovalPage(null,equipmentId,from,to,page,size));return ResponseEntity.ok(bookings.pendingApprovalPage(user.institutionId(),equipmentId,from,to,page,size));}
    private User current(HttpSession session){return session.getAttribute("authenticatedUser") instanceof User u?u:null;}
    private boolean manager(User user){return user!=null&&user.institutionId()!=null&&Set.of("LAB_MANAGER","INSTITUTION_ADMIN").contains(user.role());}
    private ResponseEntity<?> denied(User user){return ResponseEntity.status(user==null?401:403).body(Map.of("error",user==null?"Sign in first.":"Manager access is required."));}
    private ResponseEntity<?> unauthorized(){return ResponseEntity.status(401).body(Map.of("error","Sign in first."));}
}
