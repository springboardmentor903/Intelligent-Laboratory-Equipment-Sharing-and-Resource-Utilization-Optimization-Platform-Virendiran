package com.labresource.platform.auth;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

@Service
public class SharingAnalyticsService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private static final long CACHE_TTL_NANOS = Duration.ofSeconds(20).toNanos();
    private final PostgresDatabase database;
    private final Map<String,CacheEntry> cache = new ConcurrentHashMap<>();

    public SharingAnalyticsService(PostgresDatabase database) { this.database = database; }

    public Map<String,Object> summary(long institutionId, LocalDate from, LocalDate to) {
        return cached("summary|"+institutionId+"|"+from+"|"+to,()->loadSummary(institutionId,from,to));
    }

    private Map<String,Object> loadSummary(long institutionId, LocalDate from, LocalDate to) {
        validateRange(from,to);
        List<UsageSlice> slices = usage(institutionId,null,from,to);
        long provided=0, used=0;
        BigDecimal earned=BigDecimal.ZERO, owed=BigDecimal.ZERO;
        for (UsageSlice s:slices) {
            if(s.ownerId==institutionId){provided+=s.minutes;earned=earned.add(amount(s.minutes,s.rate));}
            if(s.partnerId==institutionId){used+=s.minutes;owed=owed.add(amount(s.minutes,s.rate));}
        }
        Map<String,Object> counts=bookingCounts(institutionId,null,from,to);
        Map<String,Object> expected=expectedFees(institutionId,from,to);
        Map<String,Object> external=externalUsage(institutionId,from,to);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("institutionId",institutionId);result.put("from",from);result.put("to",to);
        result.put("hoursProvided",hours(provided));result.put("hoursUsed",hours(used));
        result.put("feesEarned",money(earned));result.put("feesOwed",money(owed));
        result.put("expectedFees",money((BigDecimal)expected.get("total")));
        result.put("expectedFeesEarned",money((BigDecimal)expected.get("earned")));
        result.put("expectedFeesOwed",money((BigDecimal)expected.get("owed")));
        result.put("bookingCount",counts.get("bookings"));result.put("noShowCount",counts.get("noShows"));result.put("noShowRate",counts.get("noShowRate"));
        result.put("activeAgreements",agreementCount(institutionId,"ACTIVE",false));
        result.put("partners",partnerCount(institutionId));result.put("agreementsExpiringSoon",expiringCount(institutionId));
        result.put("externalUsageMinutes",external.get("externalMinutes"));result.put("totalEquipmentUsageMinutes",external.get("totalMinutes"));result.put("externalSharePercent",external.get("sharePercent"));
        return result;
    }

    public Map<String,Object> trends(long institutionId,LocalDate from,LocalDate to,String grouping,Long partnerId){
        String group="monthly".equalsIgnoreCase(grouping)?"monthly":"weekly";
        return cached("trends|"+institutionId+"|"+partnerId+"|"+from+"|"+to+"|"+group,()->loadTrends(institutionId,from,to,group,partnerId));
    }

    private Map<String,Object> loadTrends(long institutionId,LocalDate from,LocalDate to,String grouping,Long partnerId){
        validateRange(from,to);String group=grouping;
        LocalDate first=periodStart(from,group),last=periodStart(to,group);Map<LocalDate,Trend> result=new LinkedHashMap<>();
        for(LocalDate p=first;!p.isAfter(last);p=nextPeriod(p,group))result.put(p,new Trend());
        OffsetDateTime rangeStart=boundary(from),rangeEnd=boundary(to.plusDays(1));
        for(UsageSlice s:usage(institutionId,partnerId,from,to)){
            OffsetDateTime cursor=s.startedAt.isBefore(rangeStart)?rangeStart:s.startedAt;
            OffsetDateTime end=cursor.plusMinutes(s.minutes);if(end.isAfter(rangeEnd))end=rangeEnd;
            while(cursor.isBefore(end)){
                LocalDate period=periodStart(cursor.atZoneSameInstant(ZONE).toLocalDate(),group);OffsetDateTime next=boundary(nextPeriod(period,group));OffsetDateTime segmentEnd=end.isBefore(next)?end:next;long minutes=Duration.between(cursor,segmentEnd).toMinutes();Trend t=result.get(period);
                if(t!=null&&minutes>0){if(s.ownerId==institutionId){t.provided+=minutes;t.earned=t.earned.add(amount(minutes,s.rate));}if(s.partnerId==institutionId){t.used+=minutes;t.owed=t.owed.add(amount(minutes,s.rate));}}
                cursor=segmentEnd;
            }
        }
        List<Map<String,Object>> items=new ArrayList<>();for(var e:result.entrySet()){Trend t=e.getValue();Map<String,Object> row=new LinkedHashMap<>();row.put("period",e.getKey());row.put("hoursProvided",hours(t.provided));row.put("hoursUsed",hours(t.used));row.put("feesEarned",money(t.earned));row.put("feesOwed",money(t.owed));items.add(row);}
        return Map.of("grouping",group,"from",from,"to",to,"items",items);
    }

    public Map<String,Object> partners(long institutionId,LocalDate from,LocalDate to,String sort,String direction,int page,int size){
        int safePage=Math.min(100_000,Math.max(0,page)),safeSize=Math.min(100,Math.max(1,size));String safeSort=sort!=null&&Set.of("used","earned","owed","balance","name","provided").contains(sort)?sort:"provided";String safeDirection="asc".equalsIgnoreCase(direction)?"asc":"desc";
        return cached("partners|"+institutionId+"|"+from+"|"+to+"|"+safeSort+"|"+safeDirection+"|"+safePage+"|"+safeSize,()->loadPartners(institutionId,from,to,safeSort,safeDirection,safePage,safeSize));
    }

    private Map<String,Object> loadPartners(long institutionId,LocalDate from,LocalDate to,String sort,String direction,int page,int size){
        validateRange(from,to);Map<Long,Partner> partners=partnerBase(institutionId,from,to);
        for(UsageSlice s:usage(institutionId,null,from,to)){
            long other=s.ownerId==institutionId?s.partnerId:s.ownerId;if(other==institutionId)continue;
            Partner p=partners.get(other);if(p==null)continue;
            if(s.ownerId==institutionId){p.provided+=s.minutes;p.earned=p.earned.add(amount(s.minutes,s.rate));}
            if(s.partnerId==institutionId){p.used+=s.minutes;p.owed=p.owed.add(amount(s.minutes,s.rate));}
        }
        Comparator<Partner> comparator=switch(sort==null?"provided":sort){case "used"->Comparator.comparingLong(p->p.used);case "earned"->Comparator.comparing(p->p.earned);case "owed"->Comparator.comparing(p->p.owed);case "balance"->Comparator.comparing(p->p.earned.subtract(p.owed));default->Comparator.comparingLong(p->p.provided);};
        if("name".equals(sort))comparator=Comparator.comparing(p->p.name,String.CASE_INSENSITIVE_ORDER);
        if("desc".equalsIgnoreCase(direction))comparator=comparator.reversed();
        List<Partner> rows=new ArrayList<>(partners.values());rows.sort(comparator.thenComparing(p->p.name,String.CASE_INSENSITIVE_ORDER));
        int safePage=Math.min(100_000,Math.max(0,page)),safeSize=Math.min(100,Math.max(1,size)),start=Math.min(rows.size(),safePage*safeSize),end=Math.min(rows.size(),start+safeSize);
        List<Map<String,Object>> items=new ArrayList<>();for(Partner p:rows.subList(start,end)){Map<String,Object> r=new LinkedHashMap<>();r.put("institutionId",p.id);r.put("institutionName",p.name);r.put("hoursProvided",hours(p.provided));r.put("hoursUsed",hours(p.used));r.put("feesEarned",money(p.earned));r.put("feesOwed",money(p.owed));r.put("balance",money(p.earned.subtract(p.owed)));items.add(r);}
        return page(items,safePage,safeSize,rows.size());
    }

    public Map<String,Object> report(long institutionId,long partnerId,LocalDate from,LocalDate to){
        return cached("report|"+institutionId+"|"+partnerId+"|"+from+"|"+to,()->loadReport(institutionId,partnerId,from,to));
    }

    private Map<String,Object> loadReport(long institutionId,long partnerId,LocalDate from,LocalDate to){
        validateRange(from,to);List<UsageSlice> slices=usage(institutionId,partnerId,from,to);Direction forward=new Direction(),reverse=new Direction();
        for(UsageSlice s:slices){if(s.ownerId==institutionId){forward.minutes+=s.minutes;forward.fees=forward.fees.add(amount(s.minutes,s.rate));}else{reverse.minutes+=s.minutes;reverse.fees=reverse.fees.add(amount(s.minutes,s.rate));}}
        Map<String,Object> counts=bookingCounts(institutionId,partnerId,from,to);long total=(long)counts.get("bookings"),noShows=(long)counts.get("noShows");
        List<Map<String,Object>> agreements=agreementDetails(institutionId,partnerId);
        Map<String,Object> out=new LinkedHashMap<>();out.put("institutionId",institutionId);out.put("partnerInstitutionId",partnerId);out.put("from",from);out.put("to",to);
        out.put("providedDirection",directionMap(institutionId,partnerId,forward));out.put("usedDirection",directionMap(partnerId,institutionId,reverse));
        out.put("hoursTotal",hours(forward.minutes+reverse.minutes));out.put("feesBalance",money(forward.fees.subtract(reverse.fees)));out.put("bookingCount",total);out.put("noShowCount",noShows);out.put("noShowRate",counts.get("noShowRate"));
        out.put("monthlyTrends",trends(institutionId,from,to,"monthly",partnerId).get("items"));out.put("agreements",agreements);return out;
    }

    public Map<String,Object> equipment(long institutionId,LocalDate from,LocalDate to,String sort,String direction,int page,int size){
        int safePage=Math.min(100_000,Math.max(0,page)),safeSize=Math.min(100,Math.max(1,size));String safeSort=sort!=null&&Set.of("fees","name","minutes").contains(sort)?sort:"minutes";String safeDirection="asc".equalsIgnoreCase(direction)?"asc":"desc";
        return cached("equipment|"+institutionId+"|"+from+"|"+to+"|"+safeSort+"|"+safeDirection+"|"+safePage+"|"+safeSize,()->loadEquipment(institutionId,from,to,safeSort,safeDirection,safePage,safeSize));
    }

    private Map<String,Object> loadEquipment(long institutionId,LocalDate from,LocalDate to,String sort,String direction,int page,int size){
        validateRange(from,to);Map<Long,Equipment> equipment=new HashMap<>();
        String sql="SELECT a.owner_institution_id,a.partner_institution_id,i.id,i.name,i.asset_tag,COALESCE(l.external_share_percentage,0) FROM sharing_agreements a JOIN instruments i ON i.id=a.equipment_id LEFT JOIN sharing_listings l ON l.equipment_id=i.id WHERE a.owner_institution_id=? AND EXISTS(SELECT 1 FROM bookings b JOIN usage_logs ul ON ul.booking_id=b.id WHERE b.agreement_id=a.id AND ul.actual_start_time<? AND COALESCE(ul.actual_end_time,CURRENT_TIMESTAMP)>?) GROUP BY a.owner_institution_id,a.partner_institution_id,i.id,i.name,i.asset_tag,l.external_share_percentage";
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement(sql)){p.setLong(1,institutionId);p.setObject(2,boundary(to.plusDays(1)));p.setObject(3,boundary(from));try(ResultSet rs=p.executeQuery()){while(rs.next()){long id=rs.getLong(3);equipment.putIfAbsent(id,new Equipment(id,rs.getString(4),rs.getString(5),rs.getBigDecimal(6)));}}}catch(SQLException e){throw failure("Could not load shared equipment analytics.",e);}
        for(UsageSlice s:usage(institutionId,null,from,to))if(s.ownerId==institutionId){Equipment e=equipment.get(s.equipmentId);if(e!=null){e.minutes+=s.minutes;e.earned=e.earned.add(amount(s.minutes,s.rate));}}
        Comparator<Equipment> comparator=switch(sort==null?"minutes":sort){case "fees"->Comparator.comparing(e->e.earned);case "name"->Comparator.comparing(e->e.name,String.CASE_INSENSITIVE_ORDER);default->Comparator.comparingLong(e->e.minutes);};if("desc".equalsIgnoreCase(direction))comparator=comparator.reversed();
        List<Equipment> rows=new ArrayList<>(equipment.values());rows.sort(comparator.thenComparing(e->e.name,String.CASE_INSENSITIVE_ORDER));int safePage=Math.min(100_000,Math.max(0,page)),safeSize=Math.min(100,Math.max(1,size)),start=Math.min(rows.size(),safePage*safeSize),end=Math.min(rows.size(),start+safeSize);
        List<Map<String,Object>> items=new ArrayList<>();for(Equipment e:rows.subList(start,end)){Map<String,Object> r=new LinkedHashMap<>();r.put("equipmentId",e.id);r.put("name",e.name);r.put("assetTag",e.assetTag);r.put("providedMinutes",e.minutes);r.put("providedHours",hours(e.minutes));r.put("feesEarned",money(e.earned));r.put("externalSharePercentage",e.share);items.add(r);}return page(items,safePage,safeSize,rows.size());
    }

    private List<UsageSlice> usage(long institutionId,Long partnerId,LocalDate from,LocalDate to){
        String pair=partnerId==null?"(a.owner_institution_id=? OR a.partner_institution_id=?)":"((a.owner_institution_id=? AND a.partner_institution_id=?) OR (a.owner_institution_id=? AND a.partner_institution_id=?))";
        String sql="SELECT a.owner_institution_id,a.partner_institution_id,i.id,a.fee_per_hour,ul.actual_start_time,GREATEST(0,FLOOR(EXTRACT(EPOCH FROM (LEAST(COALESCE(ul.actual_end_time,CURRENT_TIMESTAMP),?)-GREATEST(ul.actual_start_time,?)))/60))::bigint FROM sharing_agreements a JOIN bookings b ON b.agreement_id=a.id JOIN usage_logs ul ON ul.booking_id=b.id JOIN instruments i ON i.id=b.instrument_id WHERE "+pair+" AND ul.actual_start_time<? AND COALESCE(ul.actual_end_time,CURRENT_TIMESTAMP)>?";
        List<UsageSlice> result=new ArrayList<>();try(Connection c=database.open();PreparedStatement p=c.prepareStatement(sql)){int at=1;p.setObject(at++,boundary(to.plusDays(1)));p.setObject(at++,boundary(from));if(partnerId==null){p.setLong(at++,institutionId);p.setLong(at++,institutionId);}else{p.setLong(at++,institutionId);p.setLong(at++,partnerId);p.setLong(at++,partnerId);p.setLong(at++,institutionId);}p.setObject(at++,boundary(to.plusDays(1)));p.setObject(at,boundary(from));try(ResultSet rs=p.executeQuery()){while(rs.next())result.add(new UsageSlice(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getBigDecimal(4),rs.getObject(5,OffsetDateTime.class),rs.getLong(6)));}}catch(SQLException e){throw failure("Could not calculate sharing usage analytics.",e);}return result;
    }

    private Map<String,Object> bookingCounts(long institutionId,Long partnerId,LocalDate from,LocalDate to){String pair=partnerId==null?"(a.owner_institution_id=? OR a.partner_institution_id=?)":"((a.owner_institution_id=? AND a.partner_institution_id=?) OR (a.owner_institution_id=? AND a.partner_institution_id=?))";String sql="SELECT COUNT(*),COUNT(*) FILTER (WHERE b.status='NO_SHOW'),COUNT(*) FILTER (WHERE b.status IN ('COMPLETED','IN_USE','NO_SHOW')) FROM bookings b JOIN sharing_agreements a ON a.id=b.agreement_id WHERE "+pair+" AND b.start_time>=? AND b.start_time<?";try(Connection c=database.open();PreparedStatement p=c.prepareStatement(sql)){int at=1;if(partnerId==null){p.setLong(at++,institutionId);p.setLong(at++,institutionId);}else{p.setLong(at++,institutionId);p.setLong(at++,partnerId);p.setLong(at++,partnerId);p.setLong(at++,institutionId);}p.setObject(at++,boundary(from));p.setObject(at,boundary(to.plusDays(1)));try(ResultSet rs=p.executeQuery()){rs.next();long total=rs.getLong(1),no=rs.getLong(2),eligible=rs.getLong(3);return Map.of("bookings",total,"noShows",no,"noShowRate",eligible==0?BigDecimal.ZERO:setScale(BigDecimal.valueOf(no).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(eligible),2,RoundingMode.HALF_UP)));}}catch(SQLException e){throw failure("Could not count agreement bookings.",e);}}

    private Map<String,Object> expectedFees(long institutionId,LocalDate from,LocalDate to){String sql="SELECT a.owner_institution_id,a.partner_institution_id,SUM(EXTRACT(EPOCH FROM (b.end_time-b.start_time))/60*a.fee_per_hour/60) FROM bookings b JOIN sharing_agreements a ON a.id=b.agreement_id WHERE (a.owner_institution_id=? OR a.partner_institution_id=?) AND b.status IN ('PENDING_APPROVAL','CONFIRMED') AND b.start_time>=? AND b.start_time<? GROUP BY a.owner_institution_id,a.partner_institution_id";BigDecimal earned=BigDecimal.ZERO,owed=BigDecimal.ZERO;try(Connection c=database.open();PreparedStatement p=c.prepareStatement(sql)){p.setLong(1,institutionId);p.setLong(2,institutionId);p.setObject(3,boundary(from));p.setObject(4,boundary(to.plusDays(1)));try(ResultSet rs=p.executeQuery()){while(rs.next()){BigDecimal value=rs.getBigDecimal(3);if(rs.getLong(1)==institutionId)earned=earned.add(value);if(rs.getLong(2)==institutionId)owed=owed.add(value);}}}catch(SQLException e){throw failure("Could not calculate expected sharing fees.",e);}Map<String,Object> m=new HashMap<>();m.put("earned",earned);m.put("owed",owed);m.put("total",earned.add(owed));return m;}

    private Map<String,Object> externalUsage(long institutionId,LocalDate from,LocalDate to){String sql="SELECT COALESCE(SUM(CASE WHEN b.agreement_id IS NOT NULL THEN GREATEST(0,FLOOR(EXTRACT(EPOCH FROM (LEAST(COALESCE(ul.actual_end_time,CURRENT_TIMESTAMP),?)-GREATEST(ul.actual_start_time,?)))/60)) ELSE 0 END),0),COALESCE(SUM(GREATEST(0,FLOOR(EXTRACT(EPOCH FROM (LEAST(COALESCE(ul.actual_end_time,CURRENT_TIMESTAMP),?)-GREATEST(ul.actual_start_time,?)))/60))),0) FROM usage_logs ul JOIN instruments i ON i.id=ul.instrument_id LEFT JOIN bookings b ON b.id=ul.booking_id WHERE i.owner_institution_id=? AND ul.actual_start_time<? AND COALESCE(ul.actual_end_time,CURRENT_TIMESTAMP)>?";try(Connection c=database.open();PreparedStatement p=c.prepareStatement(sql)){int at=1;for(int i=0;i<2;i++){p.setObject(at++,boundary(to.plusDays(1)));p.setObject(at++,boundary(from));}p.setLong(at++,institutionId);p.setObject(at++,boundary(to.plusDays(1)));p.setObject(at,boundary(from));try(ResultSet rs=p.executeQuery()){rs.next();long external=rs.getLong(1),total=rs.getLong(2);Map<String,Object> m=new HashMap<>();m.put("externalMinutes",external);m.put("totalMinutes",total);m.put("sharePercent",total==0?BigDecimal.ZERO:setScale(BigDecimal.valueOf(external).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(total),2,RoundingMode.HALF_UP)));return m;}}catch(SQLException e){throw failure("Could not calculate external usage share.",e);}}

    private Map<Long,Partner> partnerBase(long institutionId,LocalDate from,LocalDate to){String sql="SELECT x.id,x.name FROM (SELECT CASE WHEN a.owner_institution_id=? THEN a.partner_institution_id ELSE a.owner_institution_id END partner_id FROM sharing_agreements a WHERE (a.owner_institution_id=? OR a.partner_institution_id=?) AND EXISTS(SELECT 1 FROM bookings b WHERE b.agreement_id=a.id AND b.start_time>=? AND b.start_time<?)) q JOIN institutions x ON x.id=q.partner_id GROUP BY x.id,x.name";Map<Long,Partner> result=new HashMap<>();try(Connection c=database.open();PreparedStatement p=c.prepareStatement(sql)){p.setLong(1,institutionId);p.setLong(2,institutionId);p.setLong(3,institutionId);p.setObject(4,boundary(from));p.setObject(5,boundary(to.plusDays(1)));try(ResultSet rs=p.executeQuery()){while(rs.next())result.put(rs.getLong(1),new Partner(rs.getLong(1),rs.getString(2)));}}catch(SQLException e){throw failure("Could not load institution partners.",e);}return result;}

    private List<Map<String,Object>> agreementDetails(long institutionId,long partnerId){String sql="SELECT a.id,a.owner_institution_id,oi.name,a.partner_institution_id,pi.name,i.name,a.start_date,a.end_date,a.status,a.fee_per_hour FROM sharing_agreements a JOIN institutions oi ON oi.id=a.owner_institution_id JOIN institutions pi ON pi.id=a.partner_institution_id JOIN instruments i ON i.id=a.equipment_id WHERE (a.owner_institution_id=? AND a.partner_institution_id=?) OR (a.owner_institution_id=? AND a.partner_institution_id=?) ORDER BY a.start_date DESC,a.id DESC";List<Map<String,Object>> out=new ArrayList<>();try(Connection c=database.open();PreparedStatement p=c.prepareStatement(sql)){p.setLong(1,institutionId);p.setLong(2,partnerId);p.setLong(3,partnerId);p.setLong(4,institutionId);try(ResultSet rs=p.executeQuery()){while(rs.next()){Map<String,Object> m=new LinkedHashMap<>();m.put("agreementId",rs.getLong(1));m.put("ownerInstitutionId",rs.getLong(2));m.put("ownerInstitution",rs.getString(3));m.put("partnerInstitutionId",rs.getLong(4));m.put("partnerInstitution",rs.getString(5));m.put("equipmentName",rs.getString(6));m.put("startDate",rs.getObject(7,LocalDate.class));m.put("endDate",rs.getObject(8,LocalDate.class));m.put("status","ACTIVE".equals(rs.getString(9))&&rs.getObject(8,LocalDate.class).isBefore(LocalDate.now(ZONE))?"EXPIRED":rs.getString(9));m.put("feePerHour",rs.getBigDecimal(10));out.add(m);}}}catch(SQLException e){throw failure("Could not load partnership agreements.",e);}return out;}

    private long agreementCount(long institutionId,String status,boolean expiring){String sql="SELECT COUNT(*) FROM sharing_agreements WHERE (owner_institution_id=? OR partner_institution_id=?) AND status=? AND start_date<=CURRENT_DATE AND end_date>=CURRENT_DATE"+(expiring?" AND end_date<=CURRENT_DATE+INTERVAL '30 days'":"");try(Connection c=database.open();PreparedStatement p=c.prepareStatement(sql)){p.setLong(1,institutionId);p.setLong(2,institutionId);p.setString(3,status);try(ResultSet rs=p.executeQuery()){rs.next();return rs.getLong(1);}}catch(SQLException e){throw failure("Could not count agreements.",e);}}
    private long expiringCount(long institutionId){return agreementCount(institutionId,"ACTIVE",true);}
    private long partnerCount(long institutionId){try(Connection c=database.open();PreparedStatement p=c.prepareStatement("SELECT COUNT(DISTINCT CASE WHEN owner_institution_id=? THEN partner_institution_id ELSE owner_institution_id END) FROM sharing_agreements WHERE (owner_institution_id=? OR partner_institution_id=?) AND status='ACTIVE' AND start_date<=CURRENT_DATE AND end_date>=CURRENT_DATE")){p.setLong(1,institutionId);p.setLong(2,institutionId);p.setLong(3,institutionId);try(ResultSet rs=p.executeQuery()){rs.next();return rs.getLong(1);}}catch(SQLException e){throw failure("Could not count sharing partners.",e);}}
    private Map<String,Object> directionMap(long provider,long recipient,Direction d){Map<String,Object> m=new LinkedHashMap<>();m.put("providerInstitutionId",provider);m.put("recipientInstitutionId",recipient);m.put("hours",hours(d.minutes));m.put("fees",money(d.fees));return m;}
    private OffsetDateTime boundary(LocalDate date){return date.atStartOfDay(ZONE).toOffsetDateTime();}
    private void validateRange(LocalDate from,LocalDate to){if(from==null||to==null||to.isBefore(from)||to.isAfter(LocalDate.now(ZONE).plusYears(5))||from.isBefore(LocalDate.of(2000,1,1)))throw new BookingService.BookingException(400,"Choose a valid analytics period.");}
    private LocalDate periodStart(LocalDate date,String group){return "monthly".equals(group)?date.withDayOfMonth(1):date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));}
    private LocalDate nextPeriod(LocalDate date,String group){return "monthly".equals(group)?date.plusMonths(1):date.plusWeeks(1);}
    private BigDecimal amount(long minutes,BigDecimal rate){return BigDecimal.valueOf(minutes).multiply(rate).divide(BigDecimal.valueOf(60),6,RoundingMode.HALF_UP);}
    private BigDecimal money(BigDecimal amount){return setScale(amount);}
    private BigDecimal setScale(BigDecimal amount){return amount.setScale(2,RoundingMode.HALF_UP);}
    private BigDecimal hours(long minutes){return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60),2,RoundingMode.HALF_UP);}
    private Map<String,Object> page(List<?> items,int page,int size,long total){Map<String,Object> m=new LinkedHashMap<>();m.put("items",items);m.put("page",page);m.put("size",size);m.put("totalItems",total);m.put("totalPages",(int)Math.ceil((double)total/size));return m;}
    @SuppressWarnings("unchecked")
    private <T> T cached(String key,Supplier<T> loader){
        long now=System.nanoTime();CacheEntry hit=cache.get(key);if(hit!=null&&now<hit.expiresAt)return (T)hit.value;
        if(hit!=null)cache.remove(key,hit);
        T value=loader.get();cache.put(key,new CacheEntry(value,System.nanoTime()+CACHE_TTL_NANOS));
        if(cache.size()>512){long current=System.nanoTime();cache.entrySet().removeIf(entry->current>=entry.getValue().expiresAt);if(cache.size()>512)cache.clear();}
        return value;
    }
    private IllegalStateException failure(String message,SQLException e){return new IllegalStateException(message,e);}
    private record CacheEntry(Object value,long expiresAt){}
    private static final class Trend{long provided,used;BigDecimal earned=BigDecimal.ZERO,owed=BigDecimal.ZERO;}
    private static final class Direction{long minutes;BigDecimal fees=BigDecimal.ZERO;}
    private static final class Partner{long id,provided,used;String name;BigDecimal earned=BigDecimal.ZERO,owed=BigDecimal.ZERO;Partner(long id,String name){this.id=id;this.name=name;}}
    private static final class Equipment{long id,minutes;String name,assetTag;BigDecimal share,earned=BigDecimal.ZERO;Equipment(long id,String name,String tag,BigDecimal share){this.id=id;this.name=name;this.assetTag=tag;this.share=share;}}
    private record UsageSlice(long ownerId,long partnerId,long equipmentId,BigDecimal rate,OffsetDateTime startedAt,long minutes){}
}
