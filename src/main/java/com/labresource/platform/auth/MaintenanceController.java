package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;

@RestController
@RequestMapping("/api/maintenance")
public class MaintenanceController {
    private final MaintenanceService maintenance;
    private final CalibrationTrackingService calibration;
    private final TechnicianTaskService tasks;
    public MaintenanceController(MaintenanceService maintenance,CalibrationTrackingService calibration,TechnicianTaskService tasks){this.maintenance=maintenance;this.calibration=calibration;this.tasks=tasks;}

    @PostMapping("/requests")
    public ResponseEntity<?> submit(@RequestBody(required=false) MaintenanceRequestBody body,HttpSession session){if(body==null)return ResponseEntity.badRequest().body(Map.of("error","Maintenance request details are required."));return ResponseEntity.status(HttpStatus.CREATED).body(maintenance.submitRequest(user(session),system(session),body.equipmentId(),body.title(),body.description(),body.priority()));}
    @GetMapping("/requests/my")
    public ResponseEntity<?> myRequests(@RequestParam(required=false) String status,@RequestParam(required=false) Long equipmentId,@RequestParam(required=false) String priority,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession session){return ResponseEntity.ok(maintenance.requests(user(session),system(session),true,status,equipmentId,priority,page,size));}
    @GetMapping("/requests")
    public ResponseEntity<?> queue(@RequestParam(required=false) String status,@RequestParam(required=false) Long equipmentId,@RequestParam(required=false) String priority,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession session){return ResponseEntity.ok(maintenance.requests(user(session),system(session),false,status,equipmentId,priority,page,size));}
    @PostMapping("/requests/{id}/approve")
    public ResponseEntity<?> approve(@PathVariable long id,@RequestBody(required=false) ReviewBody body,HttpSession session){return ResponseEntity.ok(maintenance.reviewRequest(id,user(session),system(session),true,body==null?null:body.remarks()));}
    @PostMapping("/requests/{id}/reject")
    public ResponseEntity<?> reject(@PathVariable long id,@RequestBody(required=false) ReviewBody body,HttpSession session){return ResponseEntity.ok(maintenance.reviewRequest(id,user(session),system(session),false,body==null?null:body.remarks()));}

    @GetMapping("/work-orders")
    public ResponseEntity<?> workOrders(@RequestParam(required=false) String status,@RequestParam(required=false) String type,@RequestParam(required=false) String priority,@RequestParam(required=false) Long equipmentId,@RequestParam(defaultValue="false") boolean assignedToMe,@RequestParam(required=false) Long scheduleId,@RequestParam(defaultValue="createdAt") String sortBy,@RequestParam(defaultValue="desc") String direction,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession session){return ResponseEntity.ok(maintenance.workOrders(user(session),system(session),status,type,priority,equipmentId,assignedToMe,scheduleId,sortBy,direction,page,size));}
    @PostMapping("/work-orders")
    public ResponseEntity<?> createWorkOrder(@RequestBody(required=false) WorkOrderBody body,HttpSession session){if(body==null)return ResponseEntity.badRequest().body(Map.of("error","Work order details are required."));return ResponseEntity.status(HttpStatus.CREATED).body(maintenance.createWorkOrder(user(session),system(session),body.equipmentId(),body.type(),body.title(),body.description(),body.priority(),body.scheduledAt()));}
    @GetMapping("/work-orders/{id}")
    public ResponseEntity<?> workOrder(@PathVariable long id,HttpSession session){return ResponseEntity.ok(maintenance.workOrder(id,user(session),system(session)));}
    @GetMapping("/work-orders/{id}/start-preview")
    public ResponseEntity<?> startPreview(@PathVariable long id,@RequestParam OffsetDateTime expectedEnd,HttpSession session){return ResponseEntity.ok(Map.of("bookings",maintenance.startPreview(id,user(session),system(session),expectedEnd)));}
    @PostMapping("/work-orders/{id}/assign")
    public ResponseEntity<?> assign(@PathVariable long id,@RequestBody(required=false) AssignBody body,HttpSession session){return ResponseEntity.ok(maintenance.assign(id,user(session),system(session),body==null?null:body.technicianId()));}
    @GetMapping("/technicians")
    public ResponseEntity<?> technicians(HttpSession session){return ResponseEntity.ok(maintenance.technicians(user(session),system(session)));}
    @GetMapping("/tasks/my")
    public ResponseEntity<?> myTasks(@RequestParam(required=false) String status,@RequestParam(required=false) String priority,@RequestParam(required=false) String keyword,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession session){return ResponseEntity.ok(tasks.myTasks(user(session),system(session),status,priority,keyword,page,size));}
    @GetMapping("/calibrations")
    public ResponseEntity<?> calibrations(@RequestParam(required=false) Long departmentId,@RequestParam(required=false) String state,@RequestParam(required=false) String keyword,@RequestParam(defaultValue="nextDueDate") String sortBy,@RequestParam(defaultValue="asc") String direction,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession session){return ResponseEntity.ok(calibration.overview(user(session),system(session),departmentId,state,keyword,sortBy,direction,page,size));}
    @GetMapping("/calibrations/reminders")
    public ResponseEntity<?> calibrationReminders(HttpSession session){return ResponseEntity.ok(calibration.reminders(user(session),system(session)));}
    @PostMapping("/calibrations/{equipmentId}/work-order")
    public ResponseEntity<?> createCalibrationWorkOrder(@PathVariable long equipmentId,HttpSession session){return ResponseEntity.status(HttpStatus.CREATED).body(calibration.createCalibrationOrder(user(session),system(session),equipmentId));}
    @GetMapping("/departments")
    public ResponseEntity<?> departments(HttpSession session){return ResponseEntity.ok(maintenance.departments(user(session),system(session)));}
    @PostMapping("/work-orders/{id}/start")
    public ResponseEntity<?> start(@PathVariable long id,@RequestBody(required=false) StartBody body,HttpSession session){return ResponseEntity.ok(maintenance.start(id,user(session),system(session),body==null?null:body.expectedEnd()));}
    @PostMapping("/work-orders/{id}/extend")
    public ResponseEntity<?> extend(@PathVariable long id,@RequestBody(required=false) StartBody body,HttpSession session){return ResponseEntity.ok(maintenance.extend(id,user(session),system(session),body==null?null:body.expectedEnd()));}
    @PostMapping("/work-orders/{id}/complete")
    public ResponseEntity<?> complete(@PathVariable long id,@RequestBody(required=false) CompleteBody body,HttpSession session){MaintenanceService.CalibrationCompletion details=body==null||body.calibratedAt()==null&&body.dueDate()==null?null:new MaintenanceService.CalibrationCompletion(body.calibratedAt(),body.dueDate(),body.performedBy(),body.calibrationNotes());return ResponseEntity.ok(maintenance.finish(id,user(session),system(session),false,null,body==null?null:body.resolutionNotes(),body==null?null:body.cost(),details));}
    @PostMapping("/work-orders/{id}/cancel")
    public ResponseEntity<?> cancel(@PathVariable long id,@RequestBody(required=false) CancelBody body,HttpSession session){return ResponseEntity.ok(maintenance.finish(id,user(session),system(session),true,body==null?null:body.reason(),null,null));}
    @PostMapping("/work-orders/{id}/service-logs")
    public ResponseEntity<?> note(@PathVariable long id,@RequestBody(required=false) NoteBody body,HttpSession session){return ResponseEntity.status(HttpStatus.CREATED).body(maintenance.addNote(id,user(session),system(session),body==null?null:body.note()));}

    @GetMapping("/schedules")
    public ResponseEntity<?> schedules(@RequestParam(defaultValue="false") boolean includeInactive,HttpSession session){return ResponseEntity.ok(maintenance.schedules(user(session),system(session),includeInactive));}
    @PostMapping("/schedules")
    public ResponseEntity<?> createSchedule(@RequestBody(required=false) ScheduleBody body,HttpSession session){if(body==null)return ResponseEntity.badRequest().body(Map.of("error","Schedule details are required."));return ResponseEntity.status(HttpStatus.CREATED).body(maintenance.saveSchedule(null,user(session),system(session),body.equipmentId(),body.title(),body.description(),body.repeatDays(),body.nextDueDate()));}
    @PutMapping("/schedules/{id}")
    public ResponseEntity<?> updateSchedule(@PathVariable long id,@RequestBody(required=false) ScheduleBody body,HttpSession session){if(body==null)return ResponseEntity.badRequest().body(Map.of("error","Schedule details are required."));return ResponseEntity.ok(maintenance.saveSchedule(id,user(session),system(session),body.equipmentId(),body.title(),body.description(),body.repeatDays(),body.nextDueDate()));}
    @PatchMapping("/schedules/{id}/active")
    public ResponseEntity<?> setScheduleActive(@PathVariable long id,@RequestBody(required=false) ActiveBody body,HttpSession session){return ResponseEntity.ok(maintenance.setScheduleActive(id,user(session),system(session),body!=null&&body.active()));}

    @GetMapping("/equipment/{id}/history")
    public ResponseEntity<?> history(@PathVariable long id,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession session){return ResponseEntity.ok(maintenance.equipmentHistory(id,user(session),system(session),page,size));}
    @GetMapping("/equipment/status")
    public ResponseEntity<?> equipmentStatus(HttpSession session){return ResponseEntity.ok(maintenance.equipmentStatus(user(session),system(session)));}
    @GetMapping("/downtime")
    public ResponseEntity<?> downtime(@RequestParam String scopeType,@RequestParam Long scopeId,@RequestParam LocalDate from,@RequestParam LocalDate to,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession session){return ResponseEntity.ok(maintenance.downtime(user(session),system(session),scopeType,scopeId,from,to,page,size));}

    private User user(HttpSession s){return s.getAttribute("authenticatedUser") instanceof User u?u:null;}
    private boolean system(HttpSession s){return Boolean.TRUE.equals(s.getAttribute("authenticatedAdmin"));}
    public record MaintenanceRequestBody(Long equipmentId,String title,String description,String priority){}
    public record WorkOrderBody(Long equipmentId,String type,String title,String description,String priority,OffsetDateTime scheduledAt){}
    public record ReviewBody(String remarks){}
    public record AssignBody(Long technicianId){}
    public record StartBody(OffsetDateTime expectedEnd){}
    public record CompleteBody(String resolutionNotes,BigDecimal cost,LocalDate calibratedAt,LocalDate dueDate,String performedBy,String calibrationNotes){}
    public record CancelBody(String reason){}
    public record NoteBody(String note){}
    public record ScheduleBody(Long equipmentId,String title,String description,Integer repeatDays,LocalDate nextDueDate){}
    public record ActiveBody(boolean active){}
}
