package com.labresource.platform.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.time.*;
import java.util.*;

@Service
public class CalibrationTrackingService {
    private final PostgresDatabase database;
    private final ZoneId zone;
    private final int dueSoonDays;

    public CalibrationTrackingService(PostgresDatabase database,
            @Value("${app.platform-time-zone:Asia/Kolkata}") String zone,
            @Value("${app.calibration.due-soon-days:30}") int dueSoonDays) {
        this.database=database;
        this.zone=ZoneId.of(zone);
        this.dueSoonDays=Math.max(1,dueSoonDays);
    }

    public Map<String,Object> overview(User user,boolean system,Long departmentId,String state,String keyword,
            String sortBy,String direction,int page,int size) {
        requireManager(user,system);
        if(page<0||size<1||size>100)throw bad("Page must be non-negative and size must be between 1 and 100.");
        String normalized=state==null||state.isBlank()?null:state.trim().toUpperCase(Locale.ROOT);
        if(normalized!=null&&!Set.of("VALID","DUE_SOON","EXPIRED","NONE").contains(normalized))throw bad("State must be VALID, DUE_SOON, EXPIRED or NONE.");
        if(departmentId!=null&&departmentId<1)throw bad("Department id must be positive.");if(sortBy!=null&&!Set.of("nextDueDate","equipment","department","lastCalibrationDate","daysUntilDue","state").contains(sortBy))throw bad("Unsupported calibration sort field.");if(direction!=null&&!Set.of("asc","desc").contains(direction.toLowerCase(Locale.ROOT)))throw bad("Sort direction must be asc or desc.");
        String order=switch(sortBy==null?"nextDueDate":sortBy){case "equipment"->"i.name";case "department"->"d.name";case "lastCalibrationDate"->"cr.calibrated_at";case "daysUntilDue"->"days_until_due";case "state"->"calibration_state";default->"cr.due_date";};
        String dir="asc".equalsIgnoreCase(direction)?"ASC":"DESC";
        String today=localTodaySql();
        String sql="SELECT i.id equipment_id,i.name equipment_name,i.category,i.location,i.asset_tag,d.id department_id,d.name department_name,cr.calibrated_at last_calibration_date,cr.due_date next_due_date,CASE WHEN cr.due_date IS NULL THEN NULL ELSE (cr.due_date-"+today+")::int END days_until_due,CASE WHEN cr.id IS NULL THEN 'NONE' WHEN cr.due_date<"+today+" THEN 'EXPIRED' WHEN cr.due_date<="+today+"+? THEN 'DUE_SOON' ELSE 'VALID' END calibration_state FROM instruments i LEFT JOIN departments d ON d.id=i.department_id LEFT JOIN LATERAL(SELECT id,calibrated_at,due_date FROM calibration_records WHERE instrument_id=i.id ORDER BY calibrated_at DESC,id DESC LIMIT 1) cr ON TRUE WHERE i.owner_institution_id=? AND (?::bigint IS NULL OR i.department_id=?) AND (?::text IS NULL OR (CASE WHEN cr.id IS NULL THEN 'NONE' WHEN cr.due_date<"+today+" THEN 'EXPIRED' WHEN cr.due_date<="+today+"+? THEN 'DUE_SOON' ELSE 'VALID' END)=?) AND (?::text IS NULL OR CONCAT_WS(' ',i.name,i.category,i.location,i.asset_tag,d.name) ILIKE ('%'||?||'%')) ORDER BY "+order+" "+dir+" NULLS LAST,i.name";
        Object[] args={dueSoonDays,user.institutionId(),departmentId,departmentId,normalized,dueSoonDays,normalized,keywordOrNull(keyword),keywordOrNull(keyword)};
        try(Connection c=database.open()){
            long total;try(PreparedStatement q=c.prepareStatement("SELECT COUNT(*) FROM ("+sql+") overview")){bind(q,args);try(ResultSet r=q.executeQuery()){r.next();total=r.getLong(1);}}
            List<Map<String,Object>> items=new ArrayList<>();try(PreparedStatement q=c.prepareStatement(sql+" LIMIT ? OFFSET ?")){int i=bind(q,args);q.setInt(i++,size);q.setInt(i,page*size);try(ResultSet r=q.executeQuery()){while(r.next()){Map<String,Object> row=new LinkedHashMap<>();ResultSetMetaData md=r.getMetaData();for(int x=1;x<=md.getColumnCount();x++)row.put(md.getColumnLabel(x),r.getObject(x));items.add(row);}}}
            return Map.of("items",items,"page",page,"size",size,"total",total,"totalPages",(int)Math.ceil(total/(double)size),"dueSoonDays",dueSoonDays);
        }catch(SQLException e){throw failure("Could not load calibration overview.",e);}
    }

    public List<Map<String,Object>> reminders(User user,boolean system){
        requireManager(user,system);
        String today=localTodaySql();String sql="SELECT i.id equipment_id,i.name equipment_name,i.category,d.name department_name,cr.calibrated_at last_calibration_date,cr.due_date next_due_date,(cr.due_date-"+today+")::int days_until_due,CASE WHEN cr.due_date<"+today+" THEN 'EXPIRED' ELSE 'DUE_SOON' END calibration_state,w.id work_order_id,w.work_order_number,w.status work_order_status FROM instruments i LEFT JOIN departments d ON d.id=i.department_id JOIN LATERAL(SELECT calibrated_at,due_date FROM calibration_records WHERE instrument_id=i.id ORDER BY calibrated_at DESC,id DESC LIMIT 1) cr ON TRUE LEFT JOIN LATERAL(SELECT id,work_order_number,status FROM maintenance_work_orders WHERE equipment_id=i.id AND type='CALIBRATION' AND status IN ('OPEN','ASSIGNED','IN_PROGRESS') ORDER BY created_at DESC LIMIT 1) w ON TRUE WHERE i.owner_institution_id=? AND cr.due_date<="+today+"+? ORDER BY cr.due_date ASC,i.name";
        try(Connection c=database.open();PreparedStatement q=c.prepareStatement(sql)){q.setLong(1,user.institutionId());q.setInt(2,dueSoonDays);try(ResultSet r=q.executeQuery()){List<Map<String,Object>> out=new ArrayList<>();while(r.next()){Map<String,Object> row=new LinkedHashMap<>();ResultSetMetaData md=r.getMetaData();for(int i=1;i<=md.getColumnCount();i++)row.put(md.getColumnLabel(i),r.getObject(i));out.add(row);}return out;}}catch(SQLException e){throw failure("Could not load calibration reminders.",e);}
    }

    public Map<String,Object> createCalibrationOrder(User user,boolean system,long equipmentId){
        requireManager(user,system);
        try(Connection c=database.open()){
            c.setAutoCommit(false);
            try{
                long institution;try(PreparedStatement q=c.prepareStatement("SELECT owner_institution_id FROM instruments WHERE id=? FOR UPDATE")){q.setLong(1,equipmentId);try(ResultSet r=q.executeQuery()){if(!r.next())throw missing("Equipment not found.");institution=r.getLong(1);}}
                if(institution!=user.institutionId())throw forbidden("Equipment must belong to your institution.");
                try(PreparedStatement q=c.prepareStatement("SELECT id,work_order_number FROM maintenance_work_orders WHERE equipment_id=? AND type='CALIBRATION' AND status IN ('OPEN','ASSIGNED','IN_PROGRESS') ORDER BY created_at DESC LIMIT 1")){q.setLong(1,equipmentId);try(ResultSet r=q.executeQuery()){if(r.next()){c.rollback();return Map.of("id",r.getLong(1),"workOrderNumber",r.getString(2),"existing",true);}}}
                String number=nextNumber(c);String title="Calibration due: "+equipmentName(c,equipmentId);long id;
                try(PreparedStatement q=c.prepareStatement("INSERT INTO maintenance_work_orders(work_order_number,equipment_id,type,title,description,priority,status,created_by) VALUES(?,?,'CALIBRATION',?,'Calibration renewal reminder','HIGH','OPEN',?) RETURNING id")){q.setString(1,number);q.setLong(2,equipmentId);q.setString(3,title);q.setLong(4,user.id());try(ResultSet r=q.executeQuery()){r.next();id=r.getLong(1);}}
                try(PreparedStatement q=c.prepareStatement("INSERT INTO maintenance_service_logs(work_order_id,actor_id,actor_name,previous_status,new_status,note) VALUES(?,?,?,'','OPEN','Calibration work order created from reminder.')")){q.setLong(1,id);q.setLong(2,user.id());q.setString(3,user.name());q.executeUpdate();}
                c.commit();return Map.of("id",id,"workOrderNumber",number,"equipmentId",equipmentId,"existing",false);
            }catch(RuntimeException|SQLException e){c.rollback();if(e instanceof RuntimeException x)throw x;throw (SQLException)e;}
        }catch(SQLException e){throw failure("Could not create calibration work order.",e);}
    }

    @Scheduled(cron="0 15 1 * * *",zone="${app.platform-time-zone:Asia/Kolkata}")
    public void createDueCalibrationWorkOrders(){
        try(Connection c=database.open()){
            c.setAutoCommit(false);
            String sql="SELECT i.id,i.name FROM instruments i JOIN LATERAL(SELECT due_date FROM calibration_records WHERE instrument_id=i.id ORDER BY calibrated_at DESC,id DESC LIMIT 1) cr ON TRUE WHERE cr.due_date<="+localTodaySql()+"+? AND NOT EXISTS(SELECT 1 FROM maintenance_work_orders w WHERE w.equipment_id=i.id AND w.type='CALIBRATION' AND w.status IN ('OPEN','ASSIGNED','IN_PROGRESS')) FOR UPDATE OF i SKIP LOCKED";
            try(PreparedStatement q=c.prepareStatement(sql)){q.setInt(1,dueSoonDays);try(ResultSet r=q.executeQuery()){while(r.next()){String number=nextNumber(c);long workOrderId;try(PreparedStatement insert=c.prepareStatement("INSERT INTO maintenance_work_orders(work_order_number,equipment_id,type,title,description,priority,status,scheduled_at) VALUES(?,?,'CALIBRATION',?,'Automatically created from calibration due date','HIGH','OPEN',CURRENT_TIMESTAMP) RETURNING id")){insert.setString(1,number);insert.setLong(2,r.getLong(1));insert.setString(3,"Calibration due: "+r.getString(2));try(ResultSet made=insert.executeQuery()){made.next();workOrderId=made.getLong(1);}}try(PreparedStatement log=c.prepareStatement("INSERT INTO maintenance_service_logs(work_order_id,actor_name,previous_status,new_status,note) VALUES(?,'System','', 'OPEN','Automatic calibration reminder work order.')")){log.setLong(1,workOrderId);log.executeUpdate();}}}}
            c.commit();
        }catch(SQLException e){throw failure("Could not create due calibration work orders.",e);}
    }

    private void requireManager(User user,boolean system){if(system)throw forbidden("System administrators cannot access institution calibration records.");if(user==null)throw new BookingService.BookingException(401,"Sign in to access calibration tools.");if(!Set.of("LAB_MANAGER","INSTITUTION_ADMIN").contains(user.role())||user.institutionId()==null)throw forbidden("Institution managers can access calibration tracking.");}
    private String equipmentName(Connection c,long id)throws SQLException{try(PreparedStatement q=c.prepareStatement("SELECT name FROM instruments WHERE id=?")){q.setLong(1,id);try(ResultSet r=q.executeQuery()){r.next();return r.getString(1);}}}
    private String nextNumber(Connection c)throws SQLException{try(Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT nextval('maintenance_work_order_number_seq')")){r.next();return "WO-"+LocalDate.now(zone).getYear()+"-"+String.format(Locale.ROOT,"%06d",r.getLong(1));}}
    private String keywordOrNull(String x){return x==null||x.isBlank()?null:x.trim();}
    private String localTodaySql(){return "(CURRENT_TIMESTAMP AT TIME ZONE '"+zone.getId().replace("'","''")+"')::date";}
    private int bind(PreparedStatement q,Object[] args)throws SQLException{int i=1;for(Object a:args)q.setObject(i++,a);return i;}
    private BookingService.BookingException bad(String s){return new BookingService.BookingException(400,s);}private BookingService.BookingException forbidden(String s){return new BookingService.BookingException(403,s);}private BookingService.BookingException missing(String s){return new BookingService.BookingException(404,s);}private IllegalStateException failure(String s,SQLException e){return new IllegalStateException(s,e);}
}
