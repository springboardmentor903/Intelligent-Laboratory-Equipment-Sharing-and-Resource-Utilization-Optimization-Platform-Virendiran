package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/notifications")
public class NotificationsController {
    private final NotificationsService notifications;
    private final Map<String,String> firebaseConfig;
    private final String vapidKey;
    private final boolean firebaseDeliveryConfigured;
    private final String timeZone;
    public NotificationsController(NotificationsService notifications,
            @Value("${app.notifications.firebase.api-key:}") String apiKey,
            @Value("${app.notifications.firebase.auth-domain:}") String authDomain,
            @Value("${app.notifications.firebase.project-id:}") String projectId,
            @Value("${app.notifications.firebase.messaging-sender-id:}") String senderId,
            @Value("${app.notifications.firebase.app-id:}") String appId,
            @Value("${app.notifications.firebase.vapid-key:}") String vapidKey,
            @Value("${app.notifications.firebase.service-account-base64:}") String firebaseServiceAccount,
            @Value("${app.platform-time-zone:Asia/Kolkata}") String timeZone){this.notifications=notifications;this.vapidKey=vapidKey;this.firebaseDeliveryConfigured=firebaseServiceAccount!=null&&!firebaseServiceAccount.isBlank();this.timeZone=timeZone;this.firebaseConfig=Map.of("apiKey",apiKey,"authDomain",authDomain,"projectId",projectId,"messagingSenderId",senderId,"appId",appId);}
    private User current(HttpSession s){return s.getAttribute("authenticatedUser") instanceof User u?u:null;}
    @GetMapping public ResponseEntity<?> list(@RequestParam(required=false) Boolean unread,@RequestParam(required=false) String type,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession session){Map<String,Object> result=new LinkedHashMap<>(notifications.list(current(session),unread,type,page,size));result.put("timeZone",timeZone);return ResponseEntity.ok(result);}
    @GetMapping("/unread-count") public ResponseEntity<?> count(HttpSession session){return ResponseEntity.ok(Map.of("unreadCount",notifications.unreadCount(current(session))));}
    @PatchMapping("/{id}/read") public ResponseEntity<?> read(@PathVariable long id,HttpSession session){notifications.markRead(current(session),id);return ResponseEntity.noContent().build();}
    @PostMapping("/read-all") public ResponseEntity<?> readAll(HttpSession session){return ResponseEntity.ok(Map.of("updated",notifications.markAllRead(current(session))));}
    @GetMapping("/preferences") public ResponseEntity<?> preferences(HttpSession session){return ResponseEntity.ok(notifications.preferences(current(session)));}
    @PutMapping("/preferences") public ResponseEntity<?> updatePreferences(@RequestBody(required=false) NotificationsService.Preferences body,HttpSession session){return ResponseEntity.ok(notifications.updatePreferences(current(session),body));}
    @PostMapping("/devices") public ResponseEntity<?> register(@RequestBody(required=false) NotificationsService.Device body,HttpSession session){return ResponseEntity.status(201).body(notifications.registerDevice(current(session),body));}
    @DeleteMapping("/devices") public ResponseEntity<?> remove(@RequestBody(required=false) NotificationsService.Device body,HttpSession session){return ResponseEntity.ok(notifications.removeDevice(current(session),body));}
    @GetMapping("/push-config") public ResponseEntity<?> pushConfig(HttpSession session){User user=current(session);if(user==null)throw new BookingService.BookingException(401,"Sign in first.");boolean available=firebaseConfig.values().stream().allMatch(v->v!=null&&!v.isBlank())&&vapidKey!=null&&!vapidKey.isBlank();Map<String,Object> out=new LinkedHashMap<>();out.put("available",available);out.put("deliveryConfigured",firebaseDeliveryConfigured);out.put("firebase",firebaseConfig);out.put("vapidKey",vapidKey);return ResponseEntity.ok(out);}
}
