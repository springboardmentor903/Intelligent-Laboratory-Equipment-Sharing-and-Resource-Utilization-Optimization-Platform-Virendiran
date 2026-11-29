package com.labresource.platform.auth;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ReportsService {
    public static final List<ReportDef> REGISTRY=List.of(
            new ReportDef("UTILIZATION","Utilization Report",Set.of("INSTITUTION_ADMIN","LAB_MANAGER","DEPARTMENT_HEAD","SYSTEM_ADMIN")),
            new ReportDef("DEPARTMENT_USAGE","Department Usage Report",Set.of("INSTITUTION_ADMIN","DEPARTMENT_HEAD","SYSTEM_ADMIN")),
            new ReportDef("MAINTENANCE_DOWNTIME","Maintenance and Downtime Report",Set.of("INSTITUTION_ADMIN","LAB_MANAGER","SYSTEM_ADMIN")),
            new ReportDef("SHARING","Inter-Institution Sharing Report",Set.of("INSTITUTION_ADMIN","SYSTEM_ADMIN")),
            new ReportDef("PROCUREMENT_COST","Procurement and Cost Analysis Report",Set.of("INSTITUTION_ADMIN","SYSTEM_ADMIN")));
    private final PostgresDatabase db;
    private final ConcurrentHashMap<String,Entry> previews=new ConcurrentHashMap<>();
    public ReportsService(PostgresDatabase db){this.db=db;}
    private static BookingService.BookingException err(int code,String msg){return new BookingService.BookingException(code,msg);}
    public record ReportDef(String type,String title,Set<String> roles){}
    private record Entry(long at,Map<String,Object> value){}

    public List<Map<String,Object>> available(User user,boolean system){if(!system&&user==null)throw err(401,"Sign in first.");String role=system?"SYSTEM_ADMIN":user.role();List<Map<String,Object>> out=new ArrayList<>();for(ReportDef d:REGISTRY)if(d.roles.contains(role))out.add(Map.of("type",d.type,"title",d.title,"filters",List.of("from","to","institutionId","departmentId")));return out;}
    public Map<String,Object> build(String rawType,User user,boolean system,Long requestedInstitution,Long requestedDepartment,LocalDate from,LocalDate to,boolean cached){
        ReportDef def=definition(rawType);long inst=authorizedInstitution(def,user,system,requestedInstitution);Long dept=authorizedDepartment(def,user,system,inst,requestedDepartment);
        LocalDate end=to==null?LocalDate.now():to,start=from==null?end.minusDays(29):from;if(start.isAfter(end)||end.toEpochDay()-start.toEpochDay()>3660)throw err(400,"Select a valid report period of at most 10 years.");
        Map<String,Object> filters=new LinkedHashMap<>();filters.put("institutionId",inst);filters.put("departmentId",dept);filters.put("from",start);filters.put("to",end);
        String key=def.type+"|"+inst+"|"+dept+"|"+start+"|"+end;
        if(cached){Entry e=previews.get(key);if(e!=null&&System.currentTimeMillis()-e.at<120_000)return e.value;}
        Map<String,Object> report=load(def,inst,dept,start,end,filters);
        if(cached)previews.put(key,new Entry(System.currentTimeMillis(),report));
        return report;
    }
    private ReportDef definition(String type){if(type==null)throw err(400,"Report type is required.");String n=type.trim().toUpperCase(Locale.ROOT);return REGISTRY.stream().filter(x->x.type.equals(n)).findFirst().orElseThrow(()->err(400,"Unknown report type."));}
    private long authorizedInstitution(ReportDef def,User u,boolean system,Long requested){if(system){if(!def.roles.contains("SYSTEM_ADMIN"))throw err(403,"Your role cannot access this report.");if(requested==null||requested<1)throw err(400,"System Administrators must select an institution.");return requested;}if(u==null)throw err(401,"Sign in first.");if(!def.roles.contains(u.role()))throw err(403,"Your role cannot access this report.");if(u.institutionId()==null)throw err(403,"Your account has no institution assignment.");if(requested!=null&&!requested.equals(u.institutionId()))throw err(403,"You can only report on your own institution.");return u.institutionId();}
    private Long authorizedDepartment(ReportDef def,User u,boolean system,long institution,Long requested){if(system)return requested;if(u==null)throw err(401,"Sign in first.");if("INSTITUTION_ADMIN".equals(u.role())){if(requested!=null&&!departmentBelongs(requested,institution))throw err(403,"Department must belong to the selected institution.");return requested;}if("DEPARTMENT_HEAD".equals(u.role())){Long own=departmentFor(u);if(requested!=null&&!requested.equals(own))throw err(403,"Department Heads can only access their own department.");return own;}if(requested!=null&&!departmentBelongs(requested,institution))throw err(403,"Department must belong to your institution.");return requested;}
    private boolean departmentBelongs(long id,long institution){try(Connection c=db.open();PreparedStatement p=c.prepareStatement("SELECT 1 FROM departments WHERE id=? AND institution_id=? AND is_active=TRUE")){p.setLong(1,id);p.setLong(2,institution);try(ResultSet r=p.executeQuery()){return r.next();}}catch(SQLException e){throw new IllegalStateException("Could not check department access.",e);}}
    private Long departmentFor(User u){try(Connection c=db.open();PreparedStatement p=c.prepareStatement("SELECT COALESCE(u.department_id,d.id) FROM users u LEFT JOIN departments d ON d.head_user_id=u.id WHERE u.id=? AND u.institution_id=?")){p.setLong(1,u.id());p.setLong(2,u.institutionId());try(ResultSet r=p.executeQuery()){if(!r.next()||r.getObject(1)==null)throw err(403,"Your account has no department assignment.");return r.getLong(1);}}catch(SQLException e){throw new IllegalStateException("Could not determine department access.",e);}}

    private Map<String,Object> load(ReportDef def,long inst,Long dept,LocalDate from,LocalDate to,Map<String,Object> filters){
        String scope="i.owner_institution_id=?";List<Object> args=new ArrayList<>();args.add(inst);if(dept!=null){scope+=" AND i.department_id=?";args.add(dept);}String sql;
        switch(def.type){
            case "UTILIZATION" -> {args.add(from);args.add(to);sql="SELECT i.id AS equipment_id,i.name AS equipment,d.name AS department,ROUND(100.0*SUM(s.used_minutes)/NULLIF(SUM(s.available_minutes),0),2) AS utilization_percent,AVG(i.utilization_target_percent) AS target_percent,SUM(s.used_minutes) AS used_minutes,SUM(s.available_minutes) AS available_minutes FROM instruments i LEFT JOIN departments d ON d.id=i.department_id JOIN utilization_snapshots s ON s.instrument_id=i.id AND s.snapshot_date BETWEEN ? AND ? WHERE "+scope+" GROUP BY i.id,i.name,d.name ORDER BY d.name,i.name";args=scopedArgs(dept,from,to,inst);}
            case "DEPARTMENT_USAGE" -> {sql="SELECT d.name AS department,i.name AS equipment,COUNT(DISTINCT b.id) AS bookings,ROUND(COALESCE(SUM(EXTRACT(EPOCH FROM (COALESCE(l.actual_end_time,l.actual_start_time)-l.actual_start_time))/3600.0),0)::numeric,2) AS actual_hours,COALESCE(SUM(ch.amount),0) AS usage_charges,COUNT(*) FILTER(WHERE b.status='NO_SHOW') AS no_shows FROM instruments i JOIN departments d ON d.id=i.department_id LEFT JOIN bookings b ON b.instrument_id=i.id AND b.created_at::date BETWEEN ? AND ? LEFT JOIN usage_logs l ON l.booking_id=b.id LEFT JOIN usage_charges ch ON ch.booking_id=b.id WHERE "+scope+" GROUP BY d.id,d.name,i.id,i.name ORDER BY d.name,i.name";args=scopedArgs(dept,from,to,inst);}
            case "MAINTENANCE_DOWNTIME" -> {sql="SELECT i.id AS equipment_id,i.name AS equipment,w.work_order_number,w.type,w.status,w.priority,w.scheduled_at,w.completed_at,w.cost AS maintenance_cost,COALESCE(EXTRACT(EPOCH FROM (COALESCE(dt.end_at,CURRENT_TIMESTAMP)-dt.started_at))/3600.0,0) AS downtime_hours FROM instruments i LEFT JOIN maintenance_work_orders w ON w.equipment_id=i.id AND w.created_at::date BETWEEN ? AND ? LEFT JOIN equipment_downtime dt ON dt.work_order_id=w.id WHERE "+scope+" ORDER BY i.name,w.scheduled_at";args=scopedArgs(dept,from,to,inst);}
            case "SHARING" -> {sql="SELECT i.name AS equipment,owner.name AS owner_institution,partner.name AS partner_institution,COUNT(DISTINCT ch.booking_id) AS bookings,COALESCE(SUM(ch.actual_minutes),0) AS actual_minutes,COALESCE(SUM(ch.amount),0) AS fees,COUNT(*) FILTER(WHERE b.status='NO_SHOW') AS no_shows FROM instruments i JOIN institutions owner ON owner.id=i.owner_institution_id LEFT JOIN usage_charges ch ON ch.equipment_id=i.id AND ch.charge_type='EXTERNAL' AND ch.period_end BETWEEN ? AND ? LEFT JOIN institutions partner ON partner.id=ch.user_institution_id LEFT JOIN bookings b ON b.id=ch.booking_id WHERE "+scope+" GROUP BY i.id,i.name,owner.name,partner.name ORDER BY fees DESC";args=scopedArgs(dept,from,to,inst);}
            default -> {sql="SELECT i.id AS equipment_id,i.name AS equipment,i.category,i.purchase_date,i.purchase_cost,COALESCE(mc.maintenance_cost,0) AS maintenance_cost,COALESCE(ch.usage_charges,0) AS usage_charges,CASE WHEN i.purchase_cost IS NULL OR i.purchase_cost=0 THEN NULL ELSE ROUND(100.0*(COALESCE(ch.usage_charges,0)-COALESCE(mc.maintenance_cost,0))/i.purchase_cost,2) END AS roi_percent FROM instruments i LEFT JOIN LATERAL(SELECT SUM(cost) maintenance_cost FROM maintenance_work_orders w WHERE w.equipment_id=i.id AND w.created_at::date BETWEEN ? AND ?) mc ON TRUE LEFT JOIN LATERAL(SELECT SUM(amount) usage_charges FROM usage_charges c WHERE c.equipment_id=i.id AND c.period_end BETWEEN ? AND ?) ch ON TRUE WHERE "+scope+" ORDER BY i.name";args=scopedArgs(dept,from,to,from,to,inst);}
        }
        try(Connection c=db.open();PreparedStatement p=c.prepareStatement(sql+" LIMIT 10001")){for(int i=0;i<args.size();i++)p.setObject(i+1,args.get(i));try(ResultSet rs=p.executeQuery()){ResultSetMetaData md=rs.getMetaData();List<String> columns=new ArrayList<>();for(int i=1;i<=md.getColumnCount();i++)columns.add(md.getColumnLabel(i));List<Map<String,Object>> items=new ArrayList<>();while(rs.next()){if(items.size()==10000)throw err(400,"This report exceeds the 10,000-row limit. Narrow the selected filters and try again.");Map<String,Object> r=new LinkedHashMap<>();for(int i=1;i<=md.getColumnCount();i++)r.put(md.getColumnLabel(i),rs.getObject(i));items.add(r);}Map<String,Object> totals=totals(columns,items);Map<String,Object> table=Map.of("name",def.title,"columns",columns,"rows",items);Map<String,Object> chart=chart(columns,items);return Map.of("type",def.type,"title",def.title,"filters",filters,"tables",List.of(table),"totals",totals,"chartData",chart,"generatedAt",java.time.OffsetDateTime.now());}}
        catch(SQLException e){throw new IllegalStateException("Could not generate report preview.",e);}
    }
    private static List<Object> orderedArgs(Object...args){List<Object> out=new ArrayList<>();Collections.addAll(out,args);return out;}
    private static List<Object> scopedArgs(Long departmentId,Object...prefix){List<Object> out=orderedArgs(prefix);if(departmentId!=null)out.add(departmentId);return out;}
    private static Map<String,Object> totals(List<String> cols,List<Map<String,Object>> items){Map<String,Object> out=new LinkedHashMap<>();out.put("rowCount",items.size());for(String col:cols){BigDecimal sum=BigDecimal.ZERO;boolean numeric=false;for(Map<String,Object> row:items){Object x=row.get(col);if(x instanceof Number n){numeric=true;sum=sum.add(new BigDecimal(n.toString()));}}if(numeric&&!col.equalsIgnoreCase("id")&&!col.toLowerCase(Locale.ROOT).endsWith("_id"))out.put(col,sum.setScale(2,RoundingMode.HALF_UP));}return out;}
    private static Map<String,Object> chart(List<String> cols,List<Map<String,Object>> items){String label=cols.getFirst();String metric=cols.stream().filter(x->x.contains("percent")||x.contains("hours")||x.contains("cost")||x.contains("charges")||x.equals("fees")).findFirst().orElse(null);List<Map<String,Object>> series=new ArrayList<>();if(metric!=null)for(Map<String,Object> item:items)series.add(Map.of("label",Objects.toString(item.get(label),""),"value",item.get(metric)==null?0:item.get(metric)));return Map.of("label",label,"series",series);}
}
