package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

@RestController
@RequestMapping("/api/sharing/analytics")
public class SharingAnalyticsController {
    private final SharingAnalyticsService analytics;
    private final UserRepository users;
    public SharingAnalyticsController(SharingAnalyticsService analytics,UserRepository users){this.analytics=analytics;this.users=users;}

    @GetMapping("/summary")
    public ResponseEntity<?> summary(@RequestParam(required=false) Long institutionId,@RequestParam(required=false) String from,@RequestParam(required=false) String to,HttpSession session){
        Scope scope=scope(session,institutionId);Period period=period(from,to);return ResponseEntity.ok(analytics.summary(scope.institutionId,period.from,period.to));
    }

    @GetMapping("/trends")
    public ResponseEntity<?> trends(@RequestParam(required=false) Long institutionId,@RequestParam(required=false) String from,@RequestParam(required=false) String to,@RequestParam(defaultValue="weekly") String grouping,@RequestParam(required=false) Long partnerId,HttpSession session){
        Scope scope=scope(session,institutionId);Period period=period(from,to);return ResponseEntity.ok(analytics.trends(scope.institutionId,period.from,period.to,grouping,partnerId));
    }

    @GetMapping("/partners")
    public ResponseEntity<?> partners(@RequestParam(required=false) Long institutionId,@RequestParam(required=false) String from,@RequestParam(required=false) String to,@RequestParam(defaultValue="provided") String sort,@RequestParam(defaultValue="desc") String direction,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession session){
        Scope scope=scope(session,institutionId);Period period=period(from,to);return ResponseEntity.ok(analytics.partners(scope.institutionId,period.from,period.to,sort,direction,page,size));
    }

    @GetMapping("/partnership-report")
    public ResponseEntity<?> report(@RequestParam(required=false) Long institutionId,@RequestParam long partnerId,@RequestParam(required=false) String from,@RequestParam(required=false) String to,HttpSession session){
        Scope scope=scope(session,institutionId);if(partnerId<1||partnerId==scope.institutionId)throw new BookingService.BookingException(400,"Choose a different partner institution.");Period period=period(from,to);return ResponseEntity.ok(analytics.report(scope.institutionId,partnerId,period.from,period.to));
    }

    @GetMapping("/equipment")
    public ResponseEntity<?> equipment(@RequestParam(required=false) Long institutionId,@RequestParam(required=false) String from,@RequestParam(required=false) String to,@RequestParam(defaultValue="minutes") String sort,@RequestParam(defaultValue="desc") String direction,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="10") int size,HttpSession session){
        Scope scope=scope(session,institutionId);Period period=period(from,to);return ResponseEntity.ok(analytics.equipment(scope.institutionId,period.from,period.to,sort,direction,page,size));
    }

    private Scope scope(HttpSession session,Long requestedInstitution){
        boolean systemAdmin=Boolean.TRUE.equals(session.getAttribute("authenticatedAdmin"));
        if(systemAdmin){if(requestedInstitution==null||requestedInstitution<1)throw new BookingService.BookingException(400,"Select an institution for analytics.");if(!users.institutionExists(requestedInstitution))throw new BookingService.BookingException(404,"Institution not found.");return new Scope(requestedInstitution);}
        Object value=session.getAttribute("authenticatedUser");if(!(value instanceof User user))throw new BookingService.BookingException(401,"Sign in to view sharing analytics.");
        if(!"INSTITUTION_ADMIN".equals(user.role()))throw new BookingService.BookingException(403,"Institution Administrator access is required for sharing analytics.");
        if(user.institutionId()==null)throw new BookingService.BookingException(403,"Your account is not assigned to an institution.");
        if(requestedInstitution!=null&&!requestedInstitution.equals(user.institutionId()))throw new BookingService.BookingException(403,"You can only view analytics for your own institution.");
        return new Scope(user.institutionId());
    }

    private Period period(String fromValue,String toValue){
        LocalDate today=LocalDate.now(ZoneId.of("Asia/Kolkata"));LocalDate from=parse(fromValue,today.minusMonths(11).withDayOfMonth(1));LocalDate to=parse(toValue,today);
        if(to.isBefore(from))throw new BookingService.BookingException(400,"The end date must be on or after the start date.");return new Period(from,to);
    }
    private LocalDate parse(String value,LocalDate fallback){if(value==null||value.isBlank())return fallback;try{return LocalDate.parse(value);}catch(DateTimeParseException e){throw new BookingService.BookingException(400,"Dates must use YYYY-MM-DD.");}}
    private record Scope(long institutionId){}
    private record Period(LocalDate from,LocalDate to){}
}
