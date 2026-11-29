package com.labresource.platform.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

@Service
public class TechnicianTaskService {
    private final PostgresDatabase database;private final ZoneId zone;
    public TechnicianTaskService(PostgresDatabase database,@Value("${app.platform-time-zone:Asia/Kolkata}")String zone){this.database=database;this.zone=ZoneId.of(zone);}

    public Map<String,Object> myTasks(User user,boolean system,String status,String priority,String keyword,int page,int size){
        if(system)throw forbidden("System administrators do not have technician task access.");if(user==null)throw new BookingService.BookingException(401,"Sign in to view your tasks.");if(!"LAB_TECHNICIAN".equals(user.role()))throw forbidden("My Tasks is available to Lab Technicians.");if(page<0||size<1||size>100)throw bad("Page must be non-negative and size must be between 1 and 100.");
        String state=normalize(status),level=normalize(priority);if(state!=null&&!Set.of("OPEN","ASSIGNED","IN_PROGRESS","COMPLETED","CANCELLED").contains(state))throw bad("Invalid task status.");if(level!=null&&!Set.of("LOW","MEDIUM","HIGH","URGENT").contains(level))throw bad("Invalid priority.");String term=keyword==null||keyword.isBlank()?null:keyword.trim();
        String where="w.assigned_to=? AND (?::text IS NULL OR w.status=?) AND (?::text IS NULL OR w.priority=?) AND (?::text IS NULL OR CONCAT_WS(' ',w.work_order_number,w.title,w.type,i.name) ILIKE ('%'||?||'%'))";
        try(Connection c=database.open()){
            Map<String,Long> counts=new LinkedHashMap<>();long totalOverdue=0;try(PreparedStatement q=c.prepareStatement("SELECT status,COUNT(*) total,COUNT(*) FILTER(WHERE (status IN ('OPEN','ASSIGNED') AND scheduled_at<CURRENT_TIMESTAMP) OR (status='IN_PROGRESS' AND expected_end_at<CURRENT_TIMESTAMP)) overdue FROM maintenance_work_orders WHERE assigned_to=? GROUP BY status")){q.setLong(1,user.id());try(ResultSet r=q.executeQuery()){while(r.next()){counts.put(r.getString(1),r.getLong(2));totalOverdue+=r.getLong(3);}}}
            String sql="SELECT w.id,w.work_order_number,w.equipment_id,i.name equipment_name,w.type,w.title,w.description,w.priority,w.scheduled_at,w.expected_end_at,w.status,w.created_at,(CASE WHEN w.status IN ('OPEN','ASSIGNED') AND w.scheduled_at<CURRENT_TIMESTAMP OR w.status='IN_PROGRESS' AND w.expected_end_at<CURRENT_TIMESTAMP THEN TRUE ELSE FALSE END) overdue FROM maintenance_work_orders w JOIN instruments i ON i.id=w.equipment_id WHERE "+where+" AND w.status IN ('OPEN','ASSIGNED','IN_PROGRESS') ORDER BY CASE w.priority WHEN 'URGENT' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END,w.scheduled_at,w.id";
            List<Map<String,Object>> all=new ArrayList<>();try(PreparedStatement q=c.prepareStatement(sql)){q.setLong(1,user.id());q.setString(2,state);q.setString(3,state);q.setString(4,level);q.setString(5,level);q.setString(6,term);q.setString(7,term);try(ResultSet r=q.executeQuery()){while(r.next()){Map<String,Object> row=new LinkedHashMap<>();ResultSetMetaData md=r.getMetaData();for(int i=1;i<=md.getColumnCount();i++)row.put(md.getColumnLabel(i),r.getObject(i));OffsetDateTime scheduled=r.getObject("scheduled_at",OffsetDateTime.class);boolean overdue=r.getBoolean("overdue");row.put("taskGroup",group(scheduled,overdue));all.add(row);}}}
            Map<String,List<Map<String,Object>>> groups=new LinkedHashMap<>();for(String g:List.of("OVERDUE","TODAY","THIS_WEEK","LATER"))groups.put(g,new ArrayList<>());for(Map<String,Object> t:all)groups.get((String)t.get("taskGroup")).add(t);
            int from=Math.min(page*size,all.size()),to=Math.min(from+size,all.size());Map<String,Object> statusCounts=new LinkedHashMap<>();for(String s:List.of("OPEN","ASSIGNED","IN_PROGRESS","COMPLETED","CANCELLED"))statusCounts.put(s,counts.getOrDefault(s,0L));
            Map<String,Object> out=new LinkedHashMap<>();out.put("items",all.subList(from,to));out.put("groups",groups);out.put("statusCounts",statusCounts);out.put("overdueCount",totalOverdue);out.put("page",page);out.put("size",size);out.put("total",all.size());out.put("totalPages",(int)Math.ceil(all.size()/(double)size));return out;
        }catch(SQLException e){throw new IllegalStateException("Could not load technician tasks.",e);}
    }
    private String group(OffsetDateTime scheduled,boolean overdue){if(overdue)return "OVERDUE";LocalDate date=scheduled.atZoneSameInstant(zone).toLocalDate(),today=LocalDate.now(zone);if(date.equals(today))return "TODAY";LocalDate weekEnd=today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));if(!date.isBefore(today)&&!date.isAfter(weekEnd))return "THIS_WEEK";return "LATER";}
    private String normalize(String value){return value==null||value.isBlank()?null:value.trim().toUpperCase(Locale.ROOT);}
    private BookingService.BookingException bad(String s){return new BookingService.BookingException(400,s);}private BookingService.BookingException forbidden(String s){return new BookingService.BookingException(403,s);}
}
