package com.labresource.platform.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.time.format.TextStyle;
import java.util.*;

@Service
public class UtilizationAnalyticsService {
    private static final Set<String> BOOKED = Set.of("PENDING_APPROVAL", "CONFIRMED", "IN_USE", "COMPLETED");
    private static final Set<String> DEMAND_DENOMINATOR = Set.of("COMPLETED", "IN_USE", "NO_SHOW");
    private final PostgresDatabase database;
    private final ZoneId zone;
    private final double highDemandThreshold;

    public UtilizationAnalyticsService(PostgresDatabase database,
            @Value("${app.platform-time-zone:Asia/Kolkata}") String zone,
            @Value("${app.analytics.high-demand-threshold:80}") double highDemandThreshold) {
        this.database = database;
        try { this.zone = ZoneId.of(zone); }
        catch (DateTimeException e) { throw new IllegalArgumentException("PLATFORM_TIME_ZONE must be a valid IANA time zone.", e); }
        if (highDemandThreshold < 0 || highDemandThreshold > 100) throw new IllegalArgumentException("HIGH_DEMAND_THRESHOLD must be between 0 and 100.");
        this.highDemandThreshold = highDemandThreshold;
    }

    public Map<String,Object> summary(String scopeType, Long scopeId, String period, String from, String to, User actor, boolean system) {
        Scope scope=resolveScope(scopeType,scopeId,actor,system);
        DateRange range=dateRange(period,from,to);
        try(Connection c=database.open()) {
            ScopeData data=load(c,scope,range);
            Totals totals=calculate(data,range);
            Map<String,Object> result=summaryMap(scope,range,totals);
            List<Map<String,Object>> equipment=new ArrayList<>();
            for(InstrumentData item:data.instruments.values()) {
                InstrumentTotals t=totals.byEquipment.get(item.id);
                equipment.add(row(item,t,range));
            }
            result.put("equipment",equipment);
            result.put("trend",usageTrend(data,range));
            result.put("peakHours",peakHours(data,range));
            return result;
        } catch(SQLException e) { throw new IllegalStateException("Could not calculate utilization analytics.",e); }
    }

    public Map<String,Object> idle(String scopeType,Long scopeId,String period,String from,String to,User actor,boolean system) {
        Scope scope=resolveScope(scopeType,scopeId,actor,system);DateRange range=dateRange(period,from,to);
        try(Connection c=database.open()) {ScopeData data=load(c,scope,range);Totals t=calculate(data,range);Map<String,Object> out=new LinkedHashMap<>();out.put("scopeType",scope.type);out.put("scopeId",scope.id);out.put("from",range.from);out.put("to",range.to);out.put("timeZone",zone.getId());out.put("availableMinutes",t.available);out.put("bookedMinutes",t.booked);out.put("idleMinutes",Math.max(0,t.available-t.booked));out.put("idlePercent",percent(Math.max(0,t.available-t.booked),t.available));out.put("daily",idleTrend(data,range));return out;}
        catch(SQLException e){throw new IllegalStateException("Could not calculate idle time.",e);}
    }

    public Map<String,Object> heatmap(String scopeType,Long scopeId,String period,String from,String to,User actor,boolean system) {
        Scope scope=resolveScope(scopeType,scopeId,actor,system);DateRange range=dateRange(period,from,to);
        try(Connection c=database.open()) {ScopeData data=load(c,scope,range);Map<String,Slot> slots=new HashMap<>();
            for(int day=1;day<=7;day++)for(int hour=0;hour<24;hour++)slots.put(key(day,hour),new Slot());
            for(InstrumentData instrument:data.instruments.values())for(LocalDate date=range.from;!date.isAfter(range.to);date=date.plusDays(1)) {
                List<Window> windows=windows(instrument,date);
                for(int hour=0;hour<24;hour++) {Slot slot=slots.get(key(date.getDayOfWeek().getValue(),hour));Instant h0=date.atTime(hour,0).atZone(zone).toInstant(),h1=date.atTime(hour,0).plusHours(1).atZone(zone).toInstant();
                    for(Window w:windows)slot.available+=overlap(h0,h1,w.start,w.end);
                    for(Usage use:data.usage.getOrDefault(instrument.id,List.of())) {Instant[] interval=effective(use.start,use.end,range);if(interval==null)continue;for(Window w:windows)slot.used+=overlap(h0,h1,interval[0],interval[1],w.start,w.end);}
                }
            }
            for(int day=1;day<=7;day++)for(int hour=0;hour<24;hour++){Slot slot=slots.get(key(day,hour));if(slot.available==0){LocalDate sampleMonday=LocalDate.of(2024,1,1).plusDays(day-1);Instant h0=sampleMonday.atTime(hour,0).atZone(zone).toInstant(),h1=sampleMonday.atTime(hour,0).plusHours(1).atZone(zone).toInstant();for(InstrumentData instrument:data.instruments.values())for(Window window:windows(instrument,sampleMonday))slot.available+=overlap(h0,h1,window.start,window.end);}}
            List<Map<String,Object>> values=new ArrayList<>(168);for(int day=1;day<=7;day++)for(int hour=0;hour<24;hour++){Slot s=slots.get(key(day,hour));Map<String,Object> m=new LinkedHashMap<>();m.put("day",DayOfWeek.of(day).getDisplayName(TextStyle.FULL,Locale.ENGLISH));m.put("dayOfWeek",day);m.put("hour",hour);m.put("availableMinutes",round(s.available));m.put("usedMinutes",round(s.used));m.put("utilizationPercent",percent(s.used,s.available));values.add(m);}
            return Map.of("scopeType",scope.type,"scopeId",scope.id,"from",range.from,"to",range.to,"timeZone",zone.getId(),"slots",values);
        }catch(SQLException e){throw new IllegalStateException("Could not calculate utilization heatmap.",e);}
    }

    public Map<String,Object> peaks(String scopeType,Long scopeId,String period,String from,String to,User actor,boolean system) {
        Scope scope=resolveScope(scopeType,scopeId,actor,system);DateRange range=dateRange(period,from,to);
        try(Connection c=database.open()) {ScopeData data=load(c,scope,range);double[] days=new double[8],hours=new double[24];
            for(InstrumentData i:data.instruments.values())for(Usage use:data.usage.getOrDefault(i.id,List.of()))for(LocalDate date=range.from;!date.isAfter(range.to);date=date.plusDays(1)) {
                Instant[] interval=effective(use.start,use.end,range);if(interval==null)continue;
                for(Window w:windows(i,date)){Instant a=max(interval[0],w.start),b=min(interval[1],w.end);if(!b.isAfter(a))continue;double dayTotal=minutes(a,b);days[date.getDayOfWeek().getValue()]+=dayTotal;
                    LocalDateTime cursor=LocalDateTime.ofInstant(a,zone).truncatedTo(ChronoUnit.HOURS);while(cursor.atZone(zone).toInstant().isBefore(b)){int h=cursor.getHour();Instant h0=cursor.atZone(zone).toInstant(),h1=cursor.plusHours(1).atZone(zone).toInstant();hours[h]+=overlap(a,b,h0,h1);cursor=cursor.plusHours(1);}
                }
            }
            List<Map<String,Object>> dayRows=new ArrayList<>();int busiestDay=1;for(int d=1;d<=7;d++){if(days[d]>days[busiestDay])busiestDay=d;dayRows.add(Map.of("day",DayOfWeek.of(d).getDisplayName(TextStyle.FULL,Locale.ENGLISH),"dayOfWeek",d,"usedMinutes",round(days[d])));}
            List<Map<String,Object>> hourRows=new ArrayList<>();int peakHour=0;for(int h=0;h<24;h++){if(hours[h]>hours[peakHour])peakHour=h;hourRows.add(Map.of("hour",h,"usedMinutes",round(hours[h])));}
            Object slotValue=heatmap(scopeType,scopeId,period,from,to,actor,system).get("slots");List<Map<String,Object>> heat=new ArrayList<>();if(slotValue instanceof List<?> slots)for(Object value:slots)if(value instanceof Map<?,?> map){Map<String,Object> slot=new LinkedHashMap<>();map.forEach((key,item)->{if(key instanceof String name)slot.put(name,item);});heat.add(slot);}
            List<Map<String,Object>> top=heat.stream().filter(s->s.get("utilizationPercent") instanceof Number).sorted((a,b)->{int compare=Double.compare(((Number)b.get("utilizationPercent")).doubleValue(),((Number)a.get("utilizationPercent")).doubleValue());if(compare!=0)return compare;compare=Double.compare(((Number)b.get("usedMinutes")).doubleValue(),((Number)a.get("usedMinutes")).doubleValue());if(compare!=0)return compare;compare=Integer.compare(((Number)a.get("dayOfWeek")).intValue(),((Number)b.get("dayOfWeek")).intValue());return compare!=0?compare:Integer.compare(((Number)a.get("hour")).intValue(),((Number)b.get("hour")).intValue());}).limit(5).toList();
            Map<String,Object> out=new LinkedHashMap<>();out.put("scopeType",scope.type);out.put("scopeId",scope.id);out.put("from",range.from);out.put("to",range.to);out.put("timeZone",zone.getId());out.put("busiestDay",DayOfWeek.of(busiestDay).getDisplayName(TextStyle.FULL,Locale.ENGLISH));out.put("peakHour",peakHour);out.put("days",dayRows);out.put("hours",hourRows);out.put("topSlots",top);return out;
        }catch(SQLException e){throw new IllegalStateException("Could not calculate peak usage.",e);}
    }

    public Map<String,Object> demand(String scopeType,Long scopeId,String period,String from,String to,User actor,boolean system,int page,int size,String sort,String direction,boolean highDemandOnly) {
        Scope scope=resolveScope(scopeType,scopeId,actor,system);DateRange range=dateRange(period,from,to);int safePage=Math.max(0,page),safeSize=Math.min(100,Math.max(1,size));
        try(Connection c=database.open()) {ScopeData data=load(c,scope,range);Totals totals=calculate(data,range);List<Map<String,Object>> rows=new ArrayList<>();for(InstrumentData i:data.instruments.values()){InstrumentTotals t=totals.byEquipment.get(i.id);Map<String,Object> r=row(i,t,range);if(!highDemandOnly||Boolean.TRUE.equals(r.get("highDemand")))rows.add(r);}
            Comparator<Map<String,Object>> comparator=comparator(sort,direction);rows.sort(comparator);int total=rows.size(),start=Math.min(total,safePage*safeSize),end=Math.min(total,start+safeSize);List<Map<String,Object>> items=new ArrayList<>(rows.subList(start,end));Map<String,Object> out=new LinkedHashMap<>();out.put("scopeType",scope.type);out.put("scopeId",scope.id);out.put("from",range.from);out.put("to",range.to);out.put("timeZone",zone.getId());out.put("thresholdPercent",highDemandThreshold);out.put("items",items);out.put("page",safePage);out.put("size",safeSize);out.put("totalItems",total);out.put("totalPages",(int)Math.ceil(total/(double)safeSize));return out;
        }catch(SQLException e){throw new IllegalStateException("Could not calculate demand analysis.",e);}
    }

    public Map<String,Object> idleAlerts(String scopeType,Long scopeId,User actor,boolean system) {
        Scope scope=resolveScope(scopeType,scopeId,actor,system);LocalDate to=LocalDate.now(zone).minusDays(1),from=to.minusDays(6);DateRange range=new DateRange(from,to);
        try(Connection c=database.open()) {ScopeData data=load(c,scope,range);Totals totals=calculate(data,range);List<Map<String,Object>> alerts=new ArrayList<>();for(InstrumentData i:data.instruments.values())if(Set.of("AVAILABLE","BOOKED").contains(i.status.toUpperCase(Locale.ROOT))){InstrumentTotals t=totals.byEquipment.get(i.id);Double idle=percent(Math.max(0,t.available-t.booked),t.available);if(idle!=null&&idle>=90){Map<String,Object> row=new LinkedHashMap<>();row.put("equipmentId",i.id);row.put("equipmentName",i.name);row.put("assetTag",i.assetTag);row.put("department",i.departmentName);row.put("idlePercent",round(idle));row.put("idleHours",round(Math.max(0,t.available-t.booked)/60));row.put("lastBookingEndedAt",data.lastBookingEnded.get(i.id));alerts.add(row);}}
            alerts.sort(Comparator.comparingDouble(x->-((Number)x.get("idlePercent")).doubleValue()));return Map.of("scopeType",scope.type,"scopeId",scope.id,"from",from,"to",to,"timeZone",zone.getId(),"items",alerts);
        }catch(SQLException e){throw new IllegalStateException("Could not load idle-time alerts.",e);}
    }

    public Map<String,Object> benchmark(String scopeType,Long scopeId,String period,String from,String to,User actor,boolean system) {
        Scope scope=resolveScope(scopeType,scopeId,actor,system);DateRange current=dateRange(period,from,to);DateRange previous=new DateRange(current.from.minusDays(28),current.from.minusDays(1));
        try(Connection c=database.open()){Totals now=calculate(load(c,scope,current),current),before=calculate(load(c,scope,previous),previous);Double currentRate=percent(now.used,now.available),baseline=percent(before.used,before.available);Double difference=currentRate==null||baseline==null?null:round(currentRate-baseline);String status=difference==null?"UNAVAILABLE":difference>0?"ABOVE":difference<0?"BELOW":"UNCHANGED";Map<String,Object> out=new LinkedHashMap<>();out.put("scopeType",scope.type);out.put("scopeId",scope.id);out.put("from",current.from);out.put("to",current.to);out.put("benchmarkFrom",previous.from);out.put("benchmarkTo",previous.to);out.put("timeZone",zone.getId());out.put("currentUtilizationPercent",currentRate);out.put("benchmarkUtilizationPercent",baseline);out.put("differencePercentagePoints",difference);out.put("comparisonStatus",status);return out;}
        catch(SQLException e){throw new IllegalStateException("Could not compare utilization benchmark.",e);}
    }

    public Map<String,Object> operatingHours(long equipmentId,User actor,boolean system) {
        Scope scope=resolveScope("EQUIPMENT",equipmentId,actor,system);
        try(Connection c=database.open()){InstrumentData i=load(c,scope,new DateRange(LocalDate.now(zone),LocalDate.now(zone))).instruments.get(equipmentId);List<Map<String,Object>> days=new ArrayList<>();for(int d=1;d<=7;d++){List<Hours> values=i.configured?i.hours.getOrDefault(d,List.of()):(d<=5?List.of(new Hours(LocalTime.of(9,0),LocalTime.of(17,0))):List.of());for(Hours h:values)days.add(Map.of("dayOfWeek",d,"opensAt",h.open.toString(),"closesAt",h.close.toString()));}return Map.of("equipmentId",equipmentId,"configured",i.configured,"defaultApplied",!i.configured,"timeZone",zone.getId(),"days",days);}
        catch(SQLException e){throw new IllegalStateException("Could not read equipment operating hours.",e);}
    }

    public Map<String,Object> updateOperatingHours(long equipmentId,List<DayHours> input,User actor,boolean system) {
        resolveScope("EQUIPMENT",equipmentId,actor,system);List<DayHours> days=input==null?List.of():input;Set<Integer> seen=new HashSet<>();for(DayHours day:days){if(day==null||day.dayOfWeek==null||day.dayOfWeek<1||day.dayOfWeek>7||day.opensAt==null||day.closesAt==null||!day.closesAt.isAfter(day.opensAt)||!seen.add(day.dayOfWeek))throw new BookingService.BookingException(400,"Each operating-hours day needs one valid ISO weekday (1–7), opening time and later closing time.");}
        try(Connection c=database.open()){
            c.setAutoCommit(false);
            try {
                try(PreparedStatement delete=c.prepareStatement("DELETE FROM instrument_operating_hours WHERE instrument_id=?")){delete.setLong(1,equipmentId);delete.executeUpdate();}
                try(PreparedStatement insert=c.prepareStatement("INSERT INTO instrument_operating_hours(instrument_id,day_of_week,opens_at,closes_at) VALUES(?,?,?,?)")){for(DayHours day:days){insert.setLong(1,equipmentId);insert.setInt(2,day.dayOfWeek);insert.setObject(3,day.opensAt);insert.setObject(4,day.closesAt);insert.addBatch();}insert.executeBatch();}
                try(PreparedStatement update=c.prepareStatement("UPDATE instruments SET operating_hours_configured=TRUE WHERE id=?")){update.setLong(1,equipmentId);update.executeUpdate();}
                c.commit();
            } catch(SQLException|RuntimeException e) { c.rollback();throw e; }
            return operatingHours(equipmentId,actor,system);
        }catch(SQLException e){throw new IllegalStateException("Could not update equipment operating hours.",e);}
    }

    public Map<String,Object> updateTarget(long equipmentId,Double target,User actor,boolean system){
        resolveScope("EQUIPMENT",equipmentId,actor,system);if(target!=null&&(target<0||target>100||!Double.isFinite(target)))throw new BookingService.BookingException(400,"Utilization target must be between 0 and 100 percent.");
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement("UPDATE instruments SET utilization_target_percent=? WHERE id=? RETURNING id,utilization_target_percent")){if(target==null)p.setNull(1,Types.NUMERIC);else p.setBigDecimal(1,BigDecimal.valueOf(target));p.setLong(2,equipmentId);try(ResultSet r=p.executeQuery()){r.next();Map<String,Object> out=new LinkedHashMap<>();out.put("equipmentId",r.getLong(1));out.put("targetPercent",r.getObject(2));return out;}}
        catch(SQLException e){throw new IllegalStateException("Could not update utilization target.",e);}
    }

    public Long departmentForUser(long userId){try(Connection c=database.open()){return departmentFor(c,userId);}catch(SQLException e){throw new IllegalStateException("Could not load the user's department.",e);}}

    public Map<String,Object> options(User actor,boolean system){if(!system&&(actor==null||!Set.of("INSTITUTION_ADMIN","LAB_MANAGER","DEPARTMENT_HEAD").contains(actor.role())))throw new BookingService.BookingException(actor==null?401:403,"Your role cannot access utilization analytics.");Long institution=actor==null?null:actor.institutionId(),department=null;if(actor!=null&&"DEPARTMENT_HEAD".equals(actor.role()))department=departmentForUser(actor.id());if(actor!=null&&institution==null)throw new BookingService.BookingException(403,"Your account has no institution assignment.");if(actor!=null&&"DEPARTMENT_HEAD".equals(actor.role())&&department==null)throw new BookingService.BookingException(403,"Your account has no department assignment.");
        List<Map<String,Object>> institutions=new ArrayList<>(),departments=new ArrayList<>(),equipment=new ArrayList<>();String defaultType=system?"INSTITUTION":department!=null?"DEPARTMENT":"INSTITUTION";Long defaultId=system?null:department!=null?department:institution;
        try(Connection c=database.open()){
            String institutionSql=system?"SELECT id,name FROM institutions ORDER BY name":"SELECT id,name FROM institutions WHERE id=?";try(PreparedStatement p=c.prepareStatement(institutionSql)){if(!system)p.setLong(1,Objects.requireNonNull(institution,"Institution scope is required."));try(ResultSet r=p.executeQuery()){while(r.next())institutions.add(Map.of("id",r.getLong(1),"name",r.getString(2)));}}
            String deptSql=system?"SELECT id,institution_id,name,code FROM departments WHERE is_active=TRUE ORDER BY name":department!=null?"SELECT id,institution_id,name,code FROM departments WHERE id=? AND is_active=TRUE":"SELECT id,institution_id,name,code FROM departments WHERE institution_id=? AND is_active=TRUE ORDER BY name";try(PreparedStatement p=c.prepareStatement(deptSql)){if(!system)p.setLong(1,department!=null?department:institution);try(ResultSet r=p.executeQuery()){while(r.next())departments.add(Map.of("id",r.getLong(1),"institutionId",r.getLong(2),"name",r.getString(3),"code",r.getString(4)));}}
            String equipmentSql=system?"SELECT id,name,asset_tag,owner_institution_id,department_id FROM instruments WHERE status<>'RETIRED' ORDER BY name":department!=null?"SELECT id,name,asset_tag,owner_institution_id,department_id FROM instruments WHERE department_id=? AND status<>'RETIRED' ORDER BY name":"SELECT id,name,asset_tag,owner_institution_id,department_id FROM instruments WHERE owner_institution_id=? AND status<>'RETIRED' ORDER BY name";try(PreparedStatement p=c.prepareStatement(equipmentSql)){if(!system)p.setLong(1,department!=null?department:institution);try(ResultSet r=p.executeQuery()){while(r.next()){Map<String,Object> e=new LinkedHashMap<>();e.put("id",r.getLong(1));e.put("name",r.getString(2));e.put("assetTag",r.getString(3));e.put("institutionId",r.getObject(4));e.put("departmentId",r.getObject(5));equipment.add(e);}}}
            Map<String,Object> out=new LinkedHashMap<>();out.put("role",system||actor==null?"SYSTEM_ADMIN":actor.role());out.put("timeZone",zone.getId());out.put("defaultScopeType",defaultType);out.put("defaultScopeId",defaultId);out.put("institutions",institutions);out.put("departments",departments);out.put("equipment",equipment);return out;
        }catch(SQLException e){throw new IllegalStateException("Could not load utilization filters.",e);}
    }

    public void snapshotPreviousAndBackfill() {
        LocalDate yesterday=LocalDate.now(zone).minusDays(1),first=yesterday.minusDays(89);DateRange range=new DateRange(first,yesterday);Scope scope=new Scope("INSTITUTION",0);
        try(Connection c=database.open()){ScopeData data=load(c,scope,range);try(PreparedStatement p=c.prepareStatement("INSERT INTO utilization_snapshots(instrument_id,snapshot_date,used_minutes,available_minutes,utilization_percent) VALUES(?,?,?,?,?) ON CONFLICT(instrument_id,snapshot_date) DO UPDATE SET used_minutes=EXCLUDED.used_minutes,available_minutes=EXCLUDED.available_minutes,utilization_percent=EXCLUDED.utilization_percent,updated_at=CURRENT_TIMESTAMP")){for(InstrumentData i:data.instruments.values())for(LocalDate date=first;!date.isAfter(yesterday);date=date.plusDays(1)){DateRange one=new DateRange(date,date);InstrumentTotals t=calculateOne(data,i,one);p.setLong(1,i.id);p.setObject(2,date);p.setBigDecimal(3,BigDecimal.valueOf(t.used).setScale(2,RoundingMode.HALF_UP));p.setBigDecimal(4,BigDecimal.valueOf(t.available).setScale(2,RoundingMode.HALF_UP));Double rate=percent(t.used,t.available);if(rate==null)p.setNull(5,Types.NUMERIC);else p.setBigDecimal(5,BigDecimal.valueOf(rate).setScale(3,RoundingMode.HALF_UP));p.addBatch();}p.executeBatch();}}
        catch(SQLException e){throw new IllegalStateException("Could not write daily utilization snapshots.",e);}
    }

    private Scope resolveScope(String type,Long id,User actor,boolean system) {
        String normalized=type==null?"":type.trim().toUpperCase(Locale.ROOT);if(!Set.of("EQUIPMENT","DEPARTMENT","INSTITUTION").contains(normalized)||id==null||id<1)throw new BookingService.BookingException(400,"Provide exactly one valid scopeType (EQUIPMENT, DEPARTMENT, INSTITUTION) and scopeId.");if(!system&&(actor==null||!Set.of("INSTITUTION_ADMIN","LAB_MANAGER","DEPARTMENT_HEAD").contains(actor.role())))throw new BookingService.BookingException(actor==null?401:403,"Your role cannot access utilization analytics.");
        try(Connection c=database.open()){String sql=switch(normalized){case "EQUIPMENT"->"SELECT owner_institution_id,department_id FROM instruments WHERE id=?";case "DEPARTMENT"->"SELECT institution_id,NULL::bigint FROM departments WHERE id=?";default->"SELECT id,NULL::bigint FROM institutions WHERE id=?";};Long institution=null,department=null;try(PreparedStatement p=c.prepareStatement(sql)){p.setLong(1,id);try(ResultSet r=p.executeQuery()){if(!r.next())throw new BookingService.BookingException(404,normalized.toLowerCase(Locale.ROOT)+" not found.");Object a=r.getObject(1),b=r.getObject(2);if(a!=null)institution=((Number)a).longValue();if(b!=null)department=((Number)b).longValue();}}
            if(!system){if(Set.of("INSTITUTION_ADMIN","LAB_MANAGER").contains(actor.role())){if(!Objects.equals(actor.institutionId(),institution))throw new BookingService.BookingException(403,"You can only view utilization within your own institution.");}else {Long own=departmentFor(c,actor.id());if(own==null||!Objects.equals(own,department)||"INSTITUTION".equals(normalized))throw new BookingService.BookingException(403,"Department Heads can view only their own department and its equipment.");}}
            return new Scope(normalized,id);
        }catch(SQLException e){throw new IllegalStateException("Could not verify utilization scope.",e);}
    }

    private DateRange dateRange(String period,String from,String to){LocalDate today=LocalDate.now(zone),start,end;String p=period==null||period.isBlank()?((from!=null||to!=null)?"CUSTOM":"LAST_30_DAYS"):period.trim().toUpperCase(Locale.ROOT);try{switch(p){case "TODAY"->{start=today;end=today;}case "LAST_7_DAYS"->{start=today.minusDays(6);end=today;}case "LAST_30_DAYS"->{start=today.minusDays(29);end=today;}case "CUSTOM"->{if(from==null||to==null)throw new DateTimeException("Missing date");start=LocalDate.parse(from);end=LocalDate.parse(to);}default->throw new BookingService.BookingException(400,"Choose TODAY, LAST_7_DAYS, LAST_30_DAYS, or CUSTOM.");}}catch(DateTimeException e){throw new BookingService.BookingException(400,"Date values must use YYYY-MM-DD and form a valid period.");}long count=ChronoUnit.DAYS.between(start,end)+1;if(end.isBefore(start)||count>90)throw new BookingService.BookingException(400,"Choose an inclusive date range of 1 to 90 days.");return new DateRange(start,end);}

    private ScopeData load(Connection c,Scope scope,DateRange range)throws SQLException {
        ScopeData data=new ScopeData();String where=scopeWhere(scope);boolean allInstitutions=scope.id==0&&"INSTITUTION".equals(scope.type);
        String instruments="SELECT i.id,i.name,i.asset_tag,i.status,i.department_id,d.name,i.operating_hours_configured,i.utilization_target_percent,i.category FROM instruments i LEFT JOIN departments d ON d.id=i.department_id WHERE "+where+" ORDER BY i.id";
        try(PreparedStatement p=c.prepareStatement(instruments)){if(!allInstitutions)p.setLong(1,scope.id);try(ResultSet r=p.executeQuery()){while(r.next()){Object dept=r.getObject(5);BigDecimal target=r.getBigDecimal(8);InstrumentData i=new InstrumentData(r.getLong(1),r.getString(2),r.getString(9),r.getString(3),r.getString(4),dept==null?null:((Number)dept).longValue(),r.getString(6),r.getBoolean(7),target==null?null:target.doubleValue());data.instruments.put(i.id,i);}}}
        if(data.instruments.isEmpty()&&"EQUIPMENT".equals(scope.type))throw new BookingService.BookingException(404,"Equipment not found.");
        String hours="SELECT h.instrument_id,h.day_of_week,h.opens_at,h.closes_at FROM instrument_operating_hours h JOIN instruments i ON i.id=h.instrument_id WHERE "+where+" ORDER BY h.instrument_id,h.day_of_week";
        try(PreparedStatement p=c.prepareStatement(hours)){if(!allInstitutions)p.setLong(1,scope.id);try(ResultSet r=p.executeQuery()){while(r.next()){InstrumentData i=data.instruments.get(r.getLong(1));if(i!=null)i.hours.computeIfAbsent(r.getInt(2),k->new ArrayList<>()).add(new Hours(r.getObject(3,LocalTime.class),r.getObject(4,LocalTime.class)));}}}
        Instant low=range.from.atStartOfDay(zone).toInstant(),high=range.to.plusDays(1).atStartOfDay(zone).toInstant();
        String usage="SELECT u.instrument_id,u.actual_start_time,u.actual_end_time,u.usage_type FROM usage_logs u JOIN instruments i ON i.id=u.instrument_id WHERE "+where+" AND u.actual_start_time<? AND COALESCE(u.actual_end_time,CURRENT_TIMESTAMP)>?";
        try(PreparedStatement p=c.prepareStatement(usage)){int at=1;if(!allInstitutions)p.setLong(at++,scope.id);p.setObject(at++,OffsetDateTime.ofInstant(high,zone));p.setObject(at,OffsetDateTime.ofInstant(low,zone));try(ResultSet r=p.executeQuery()){while(r.next()){OffsetDateTime end=r.getObject(3,OffsetDateTime.class);data.usage.computeIfAbsent(r.getLong(1),k->new ArrayList<>()).add(new Usage(r.getObject(2,OffsetDateTime.class).toInstant(),end==null?null:end.toInstant(),r.getString(4)));}}}
        String booking="SELECT b.instrument_id,b.start_time,b.end_time,b.status FROM bookings b JOIN instruments i ON i.id=b.instrument_id WHERE "+where+" AND b.start_time<? AND b.end_time>?";
        try(PreparedStatement p=c.prepareStatement(booking)){int at=1;if(!allInstitutions)p.setLong(at++,scope.id);p.setObject(at++,OffsetDateTime.ofInstant(high,zone));p.setObject(at,OffsetDateTime.ofInstant(low,zone));try(ResultSet r=p.executeQuery()){while(r.next())data.bookings.computeIfAbsent(r.getLong(1),k->new ArrayList<>()).add(new Booked(r.getObject(2,OffsetDateTime.class).toInstant(),r.getObject(3,OffsetDateTime.class).toInstant(),r.getString(4)));}}
        String last="SELECT b.instrument_id,MAX(b.end_time) FILTER (WHERE b.end_time<CURRENT_TIMESTAMP AND b.status NOT IN ('CANCELLED','NO_SHOW')) FROM bookings b JOIN instruments i ON i.id=b.instrument_id WHERE "+where+" GROUP BY b.instrument_id";
        try(PreparedStatement p=c.prepareStatement(last)){if(!allInstitutions)p.setLong(1,scope.id);try(ResultSet r=p.executeQuery()){while(r.next()){OffsetDateTime value=r.getObject(2,OffsetDateTime.class);data.lastBookingEnded.put(r.getLong(1),value);}}}
        return data;
    }

    private String scopeWhere(Scope s){if(s.id==0&&"INSTITUTION".equals(s.type))return "TRUE";return switch(s.type){case "EQUIPMENT"->"i.id=?";case "DEPARTMENT"->"i.department_id=?";default->"i.owner_institution_id=?";};}
    private Totals calculate(ScopeData data,DateRange range){Totals total=new Totals();for(InstrumentData i:data.instruments.values()){InstrumentTotals it=calculateOne(data,i,range);total.byEquipment.put(i.id,it);total.available+=it.available;total.used+=it.used;total.shared+=it.shared;total.booked+=it.booked;total.bookingCount+=it.bookingCount;total.noShows+=it.noShows;total.cancelled+=it.cancelled;total.totalBookings+=it.totalBookings;if(i.target!=null){total.targetWeighted+=i.target*it.available;total.targetCapacity+=it.available;}}return total;}
    private InstrumentTotals calculateOne(ScopeData data,InstrumentData instrument,DateRange range) {
        InstrumentTotals totals=new InstrumentTotals();
        for(LocalDate date=range.from;!date.isAfter(range.to);date=date.plusDays(1)) {
            List<Window> openWindows=windows(instrument,date);
            Instant dayStart=date.atStartOfDay(zone).toInstant();
            Instant dayEnd=date.plusDays(1).atStartOfDay(zone).toInstant();
            for(Window window:openWindows) totals.available+=overlap(dayStart,dayEnd,window.start,window.end);
            for(Usage usage:data.usage.getOrDefault(instrument.id,List.of())) {
                Instant[] interval=effective(usage.start,usage.end,new DateRange(date,date));
                if(interval==null) continue;
                double used=0;
                for(Window window:openWindows) used+=overlap(interval[0],interval[1],window.start,window.end);
                totals.used+=used;
                if("SHARED".equalsIgnoreCase(usage.type)) totals.shared+=used;
            }
            for(Booked booking:data.bookings.getOrDefault(instrument.id,List.of())) {
                if(BOOKED.contains(booking.status)) for(Window window:openWindows) totals.booked+=overlap(booking.start,booking.end,window.start,window.end);
                if(isOnDate(booking.start,range)) {
                    totals.totalBookings++;
                    if("NO_SHOW".equals(booking.status)) totals.noShows++;
                    if("CANCELLED".equals(booking.status)) totals.cancelled++;
                    if(DEMAND_DENOMINATOR.contains(booking.status)) totals.bookingCount++;
                }
            }
        }
        totals.booked=Math.min(totals.booked,totals.available);
        totals.sessions=data.usage.getOrDefault(instrument.id,List.of()).stream().filter(usage->effective(usage.start,usage.end,range)!=null).count();
        return totals;
    }
    private boolean isOnDate(Instant instant,DateRange range){LocalDate d=instant.atZone(zone).toLocalDate();return !d.isBefore(range.from)&&!d.isAfter(range.to);}
    private Instant[] effective(Instant start,Instant end,DateRange range){Instant low=range.from.atStartOfDay(zone).toInstant(),high=range.to.plusDays(1).atStartOfDay(zone).toInstant(),actualEnd=end==null?Instant.now():end;Instant a=max(start,low),b=min(actualEnd,high);return b.isAfter(a)?new Instant[]{a,b}:null;}
    private List<Window> windows(InstrumentData i,LocalDate date){List<Hours> hours=i.configured?i.hours.getOrDefault(date.getDayOfWeek().getValue(),List.of()):(date.getDayOfWeek().getValue()<=5?List.of(new Hours(LocalTime.of(9,0),LocalTime.of(17,0))):List.of());List<Window> out=new ArrayList<>();for(Hours h:hours){Instant a=date.atTime(h.open).atZone(zone).toInstant(),b=date.atTime(h.close).atZone(zone).toInstant();if(b.isAfter(a))out.add(new Window(a,b));}return out;}
    private List<Map<String,Object>> idleTrend(ScopeData data,DateRange range){List<Map<String,Object>> result=new ArrayList<>();for(LocalDate date=range.from;!date.isAfter(range.to);date=date.plusDays(1)){double available=0,booked=0;for(InstrumentData i:data.instruments.values()){for(Window w:windows(i,date))available+=minutes(w.start,w.end);for(Booked b:data.bookings.getOrDefault(i.id,List.of()))if(BOOKED.contains(b.status))for(Window w:windows(i,date))booked+=overlap(b.start,b.end,w.start,w.end);}double idle=Math.max(0,available-Math.min(available,booked));Map<String,Object> row=new LinkedHashMap<>();row.put("date",date);row.put("availableMinutes",round(available));row.put("bookedMinutes",round(booked));row.put("idleMinutes",round(idle));row.put("idleHours",round(idle/60));result.add(row);}return result;}
    private List<Map<String,Object>> usageTrend(ScopeData data,DateRange range){List<Map<String,Object>> result=new ArrayList<>();for(LocalDate date=range.from;!date.isAfter(range.to);date=date.plusDays(1)){double used=0;for(InstrumentData instrument:data.instruments.values())used+=calculateOne(data,instrument,new DateRange(date,date)).used;result.add(Map.of("date",date,"usedMinutes",round(used)));}return result;}
    private List<Map<String,Object>> peakHours(ScopeData data,DateRange range){double[] hours=new double[24];long[] sessions=new long[24];for(InstrumentData i:data.instruments.values())for(Usage u:data.usage.getOrDefault(i.id,List.of())){Instant[] interval=effective(u.start,u.end,range);if(interval==null)continue;LocalDate started=u.start.atZone(zone).toLocalDate();int startHour=u.start.atZone(zone).getHour();if(isOnDate(u.start,range)&&windows(i,started).stream().anyMatch(w->u.start.isBefore(w.end)&&u.start.isAfter(w.start.minusMillis(1))))sessions[startHour]++;for(LocalDate d=range.from;!d.isAfter(range.to);d=d.plusDays(1))for(Window w:windows(i,d)){Instant a=max(interval[0],w.start),b=min(interval[1],w.end);if(!b.isAfter(a))continue;LocalDateTime cursor=LocalDateTime.ofInstant(a,zone).truncatedTo(ChronoUnit.HOURS);while(cursor.atZone(zone).toInstant().isBefore(b)){hours[cursor.getHour()]+=overlap(a,b,cursor.atZone(zone).toInstant(),cursor.plusHours(1).atZone(zone).toInstant());cursor=cursor.plusHours(1);}}}List<Map<String,Object>> out=new ArrayList<>();for(int h=0;h<24;h++)out.add(Map.of("hour",h,"usedMinutes",round(hours[h]),"sessions",sessions[h]));return out;}
    private Map<String,Object> summaryMap(Scope scope,DateRange range,Totals t){Map<String,Object> out=new LinkedHashMap<>();out.put("scopeType",scope.type);out.put("scopeId",scope.id);out.put("from",range.from);out.put("to",range.to);out.put("timeZone",zone.getId());out.put("usedMinutes",round(t.used));out.put("availableMinutes",round(t.available));out.put("idleMinutes",round(Math.max(0,t.available-t.used)));out.put("utilizationPercent",percent(t.used,t.available));out.put("sharedMinutes",round(t.shared));out.put("sharedUsagePercent",percent(t.shared,t.used));out.put("targetPercent",t.targetCapacity==0?null:round(t.targetWeighted/t.targetCapacity));Double actual=percent(t.used,t.available),target=t.targetCapacity==0?null:t.targetWeighted/t.targetCapacity;out.put("targetGapPercentagePoints",actual==null||target==null?null:round(actual-target));out.put("targetStatus",actual==null||target==null?"NOT_CONFIGURED":actual>=target?"MET":"BELOW_TARGET");out.put("bookingCount",t.totalBookings);out.put("totalBookings",t.totalBookings);out.put("bookingRate",percent(t.booked,t.available));out.put("noShowRate",percent(t.noShows,t.bookingCount));out.put("cancellationRate",percent(t.cancelled,t.totalBookings));out.put("waitlistCount",0);out.put("highDemand",percent(t.booked,t.available)!=null&&percent(t.booked,t.available)>=highDemandThreshold);out.put("highDemandThresholdPercent",highDemandThreshold);return out;}
    private Map<String,Object> row(InstrumentData i,InstrumentTotals t,DateRange range){Map<String,Object> out=new LinkedHashMap<>();out.put("equipmentId",i.id);out.put("equipmentName",i.name);out.put("equipment",i.name);out.put("category",i.category);out.put("assetTag",i.assetTag);out.put("departmentId",i.departmentId);out.put("department",i.departmentName);out.put("status",i.status);out.put("usedMinutes",round(t.used));out.put("sessions",t.sessions);out.put("availableMinutes",round(t.available));out.put("utilizationPercent",percent(t.used,t.available));out.put("sharedMinutes",round(t.shared));out.put("sharedUsagePercent",percent(t.shared,t.used));out.put("bookedMinutes",round(t.booked));out.put("bookingRate",percent(t.booked,t.available));out.put("bookingCount",t.totalBookings);out.put("noShowRate",percent(t.noShows,t.bookingCount));out.put("cancellationRate",percent(t.cancelled,t.totalBookings));out.put("waitlistCount",0);out.put("highDemand",percent(t.booked,t.available)!=null&&percent(t.booked,t.available)>=highDemandThreshold);out.put("targetPercent",i.target);Double rate=percent(t.used,t.available);out.put("targetGapPercentagePoints",rate==null||i.target==null?null:round(rate-i.target));return out;}
    private Comparator<Map<String,Object>> comparator(String sort,String direction){String key=sort==null?"bookingRate":sort;Set<String> valid=Set.of("bookingRate","bookingCount","name","utilizationPercent");if(!valid.contains(key))throw new BookingService.BookingException(400,"Unsupported demand sort field.");boolean desc=direction==null||!direction.equalsIgnoreCase("asc");Comparator<Map<String,Object>> c=Comparator.comparing(m->{Object x=key.equals("name")?m.get("equipmentName"):m.get(key);return x instanceof Number?((Number)x).doubleValue():x==null?Double.NEGATIVE_INFINITY:x.toString().toLowerCase(Locale.ROOT);},(a,b)->{if(a instanceof Double&&b instanceof Double)return Double.compare((Double)a,(Double)b);return a.toString().compareTo(b.toString());});return (desc?c.reversed():c).thenComparing(m->String.valueOf(m.get("equipmentName")),String.CASE_INSENSITIVE_ORDER);}
    private Long departmentFor(Connection c,long userId)throws SQLException{try(PreparedStatement p=c.prepareStatement("SELECT department_id FROM users WHERE id=? AND is_active=TRUE")){p.setLong(1,userId);try(ResultSet r=p.executeQuery()){if(!r.next())return null;Object id=r.getObject(1);return id==null?null:((Number)id).longValue();}}}
    private Double percent(double numerator,double denominator){return denominator==0?null:round(numerator*100/denominator);}
    private double round(double value){return Math.round(value*100.0)/100.0;}
    private String key(int day,int hour){return day+":"+hour;}
    private double minutes(Instant start,Instant end){return end==null||!end.isAfter(start)?0:Duration.between(start,end).toMillis()/60000.0;}
    private double overlap(Instant a,Instant b,Instant c,Instant d){return minutes(max(a,c),min(b,d));}
    private double overlap(Instant a,Instant b,Instant c,Instant d,Instant e,Instant f){return minutes(max(a,c,e),min(b,d,f));}
    private Instant max(Instant...values){return Arrays.stream(values).max(Comparator.naturalOrder()).orElseThrow();}
    private Instant min(Instant...values){return Arrays.stream(values).min(Comparator.naturalOrder()).orElseThrow();}

    public record DayHours(Integer dayOfWeek,LocalTime opensAt,LocalTime closesAt){}
    private record Scope(String type,long id){}
    private record DateRange(LocalDate from,LocalDate to){}
    private record Hours(LocalTime open,LocalTime close){}
    private record Window(Instant start,Instant end){}
    private record Usage(Instant start,Instant end,String type){}
    private record Booked(Instant start,Instant end,String status){}
    private static final class InstrumentData {final long id;final String name,category,assetTag,status,departmentName;final Long departmentId;final boolean configured;final Double target;final Map<Integer,List<Hours>> hours=new HashMap<>();InstrumentData(long id,String n,String category,String tag,String status,Long dept,String deptName,boolean configured,Double target){this.id=id;name=n;this.category=category;assetTag=tag;this.status=status;departmentId=dept;departmentName=deptName;this.configured=configured;this.target=target;}}
    private static final class ScopeData {final Map<Long,InstrumentData> instruments=new LinkedHashMap<>();final Map<Long,List<Usage>> usage=new HashMap<>();final Map<Long,List<Booked>> bookings=new HashMap<>();final Map<Long,OffsetDateTime> lastBookingEnded=new HashMap<>();}
    private static final class Slot {double available,used;}
    private static final class InstrumentTotals {double available,used,shared,booked;long bookingCount,noShows,cancelled,totalBookings,sessions;}
    private static final class Totals {final Map<Long,InstrumentTotals> byEquipment=new LinkedHashMap<>();double available,used,shared,booked,targetWeighted,targetCapacity;long bookingCount,noShows,cancelled,totalBookings;}
}
