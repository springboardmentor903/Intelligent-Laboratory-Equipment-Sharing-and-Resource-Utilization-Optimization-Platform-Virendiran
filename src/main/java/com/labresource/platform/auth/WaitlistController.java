package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/waitlist")
public class WaitlistController {
    private final WaitlistService waitlist;
    private final SharingService sharing;
    public WaitlistController(WaitlistService waitlist, SharingService sharing) { this.waitlist=waitlist; this.sharing=sharing; }

    @PostMapping public ResponseEntity<?> join(@RequestBody(required=false) Join body,HttpSession session) {
        User user=current(session); if(user==null)return ResponseEntity.status(401).body(Map.of("error","Sign in first."));
        if(body==null)return ResponseEntity.badRequest().body(Map.of("error","Equipment and requested start/end times are required."));
        return ResponseEntity.status(201).body(waitlist.join(user,body.equipmentId(),body.startTime(),body.endTime(),sharing));
    }
    @GetMapping("/my") public ResponseEntity<?> mine(@RequestParam(required=false) String status,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="10") int size,HttpSession session){User user=current(session);return user==null?ResponseEntity.status(401).body(Map.of("error","Sign in first.")):ResponseEntity.ok(waitlist.mine(user,status,page,size));}
    @PostMapping("/{id}/accept") public ResponseEntity<?> accept(@PathVariable long id,@RequestBody(required=false) Purpose body,HttpSession session){User user=current(session);return user==null?ResponseEntity.status(401).body(Map.of("error","Sign in first.")):ResponseEntity.ok(waitlist.accept(user,id,body==null?null:body.purpose()));}
    @PostMapping("/{id}/decline") public ResponseEntity<?> decline(@PathVariable long id,HttpSession session){User user=current(session);return user==null?ResponseEntity.status(401).body(Map.of("error","Sign in first.")):ResponseEntity.ok(waitlist.decline(user,id));}
    @PostMapping("/{id}/cancel") public ResponseEntity<?> cancel(@PathVariable long id,HttpSession session){User user=current(session);return user==null?ResponseEntity.status(401).body(Map.of("error","Sign in first.")):ResponseEntity.ok(waitlist.cancel(user,id));}
    private User current(HttpSession session){return session.getAttribute("authenticatedUser") instanceof User u?u:null;}
    public record Join(Long equipmentId,String startTime,String endTime){}
    public record Purpose(String purpose){}
}
