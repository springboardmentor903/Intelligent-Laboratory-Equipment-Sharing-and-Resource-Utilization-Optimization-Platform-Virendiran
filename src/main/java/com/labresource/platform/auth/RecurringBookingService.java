package com.labresource.platform.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class RecurringBookingService {
    private final PostgresDatabase database;
    private final BookingService bookings;
    private final SharingService sharing;
    private final EquipmentStatusBroadcaster broadcaster;
    private final ZoneId zone;
    private final int maxOccurrences;
    public RecurringBookingService(PostgresDatabase database,BookingService bookings,SharingService sharing,EquipmentStatusBroadcaster broadcaster,
            @Value("${app.platform-time-zone:Asia/Kolkata}") String zone,
            @Value("${app.booking.max-series-occurrences:52}") int maxOccurrences){this.database=database;this.bookings=bookings;this.sharing=sharing;this.broadcaster=broadcaster;this.zone=ZoneId.of(zone);this.maxOccurrences=Math.max(1,maxOccurrences);}

    public List<Occurrence> generate(String startText,String endText,String frequency,int interval,List<Integer> weekdays,LocalDate until){
        if(until==null)throw bad("The recurrence until date is required.");
        if(interval<1)throw bad("Recurrence interval must be at least 1.");
        String freq=frequency==null?"":frequency.trim().toUpperCase(Locale.ROOT);
        if(!Set.of("DAILY","WEEKLY").contains(freq))throw bad("Frequency must be DAILY or WEEKLY.");
        OffsetDateTime startUtc=parse(startText,"startTime"),endUtc=parse(endText,"endTime");if(!startUtc.isAfter(OffsetDateTime.now(ZoneOffset.UTC)))throw bad("The first recurring booking must start in the future.");
        if(!endUtc.isAfter(startUtc))throw bad("End time must be after start time.");
        Duration duration=Duration.between(startUtc,endUtc);if(duration.compareTo(Duration.ofHours(8))>0)throw bad("Booking duration cannot exceed 8 hours.");
        ZonedDateTime localStart=startUtc.atZoneSameInstant(zone),localEnd=endUtc.atZoneSameInstant(zone);Duration localDuration=Duration.between(localStart.toLocalDateTime(),localEnd.toLocalDateTime());if(localDuration.isNegative()||localDuration.isZero())localDuration=duration;
        LocalDate first=localStart.toLocalDate();if(until.isBefore(first))throw bad("Until date cannot be before the first booking date.");
        TreeSet<Integer> days=new TreeSet<>();if(weekdays!=null)days.addAll(weekdays);
        if("WEEKLY".equals(freq)){if(days.isEmpty())throw bad("Select at least one weekday for a weekly series.");if(days.stream().anyMatch(d->d<1||d>7))throw bad("Weekdays must be between 1 (Monday) and 7 (Sunday).");}
        List<Occurrence> out=new ArrayList<>();
        for(LocalDate date=first;!date.isAfter(until);date=date.plusDays(1)){
            boolean selected="DAILY".equals(freq)?ChronoUnit.DAYS.between(first,date)%interval==0:
                (ChronoUnit.WEEKS.between(first.with(DayOfWeek.MONDAY),date.with(DayOfWeek.MONDAY))%interval==0&&days.contains(date.getDayOfWeek().getValue()));
            if(!selected)continue;
            if(out.size()>=maxOccurrences)throw bad("This series exceeds the configured limit of "+maxOccurrences+" occurrences.");
            ZonedDateTime localOccurrence=date.atTime(localStart.toLocalTime()).atZone(zone);
            ZonedDateTime localOccurrenceEnd=localOccurrence.toLocalDateTime().plus(localDuration).atZone(zone);
            OffsetDateTime start=localOccurrence.toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
            OffsetDateTime end=localOccurrenceEnd.toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
            out.add(new Occurrence(start,end));
        }
        if(out.isEmpty())throw bad("The recurrence rule does not generate any booking dates.");
        return out;
    }

    public Map<String,Object> preview(User user,Request request){requireBooker(user);if(request==null||request.equipmentId()==null||request.equipmentId()<1)throw bad("A valid equipmentId is required.");List<Occurrence> occurrences=generate(request.startTime(),request.endTime(),request.frequency(),request.interval(),request.weekdays(),request.untilDate());List<Map<String,Object>> rows=new ArrayList<>();try(Connection c=database.open()){
        String status;try(PreparedStatement p=c.prepareStatement("SELECT status FROM instruments WHERE id=?")){p.setLong(1,request.equipmentId());try(ResultSet r=p.executeQuery()){if(!r.next())throw new BookingService.BookingException(404,"Equipment not found.");status=r.getString(1);}}if(!Set.of("AVAILABLE","BOOKED").contains(status.toUpperCase(Locale.ROOT)))throw bad("This equipment is not currently eligible for booking.");
        for(Occurrence occurrence:occurrences){sharing.validateExternalBooking(c,user,request.equipmentId(),occurrence.start(),occurrence.end());boolean occupied=bookings.conflicts(c,request.equipmentId(),occurrence.start(),occurrence.end(),null,null);Map<String,Object> row=new LinkedHashMap<>();row.put("startTime",occurrence.start());row.put("endTime",occurrence.end());row.put("available",!occupied);row.put("reason",occupied?"Conflicts with a booking or active waitlist hold.":null);rows.add(row);}}
        catch(SQLException e){throw new IllegalStateException("Could not preview the recurring booking.",e);}
        return Map.of("timeZone",zone.getId(),"occurrences",rows,"hasConflicts",rows.stream().anyMatch(x->Boolean.FALSE.equals(x.get("available"))));
    }
    public Map<String,Object> create(User user,Request request){requireBooker(user);if(request==null||request.equipmentId()==null||request.equipmentId()<1)throw bad("A valid equipmentId is required.");if(request.purpose()==null||request.purpose().isBlank()||request.purpose().trim().length()>1000)throw bad("Purpose is required and must be at most 1000 characters.");List<Occurrence> occurrences=generate(request.startTime(),request.endTime(),request.frequency(),request.interval(),request.weekdays(),request.untilDate());String recurrenceId=UUID.randomUUID().toString();List<Booking> created=new ArrayList<>();
        try(Connection c=database.open()){c.setAutoCommit(false);try{
            try(PreparedStatement p=c.prepareStatement("INSERT INTO booking_series(recurrence_id,user_id,instrument_id,frequency,recurrence_interval,weekdays,until_date) VALUES(?,?,?,?,?,?,?)")){p.setString(1,recurrenceId);p.setLong(2,user.id());p.setLong(3,request.equipmentId());p.setString(4,request.frequency().toUpperCase(Locale.ROOT));p.setInt(5,request.interval());List<Integer> weekdayValues=request.weekdays()==null?List.of():request.weekdays();Short[] weekdayArray=new Short[weekdayValues.size()];for(int index=0;index<weekdayValues.size();index++){Integer weekday=weekdayValues.get(index);if(weekday==null)throw bad("Repeat weekdays cannot be empty values.");weekdayArray[index]=weekday.shortValue();}Array arr=c.createArrayOf("smallint",weekdayArray);p.setArray(6,arr);p.setObject(7,request.untilDate());p.executeUpdate();}
            for(Occurrence o:occurrences){BookingRequests.Create one=new BookingRequests.Create(request.equipmentId(),o.start().toString(),o.end().toString(),request.purpose());created.add(bookings.createInTransaction(c,user,one,null,"Recurring booking created.",recurrenceId));}
            c.commit();
        }catch(SQLException|RuntimeException e){c.rollback();throw e;}}
        catch(SQLException e){throw new IllegalStateException("Could not create recurring bookings.",e);}
        broadcaster.publish(request.equipmentId());return Map.of("recurrenceId",recurrenceId,"timeZone",zone.getId(),"bookings",created,"message",created.size()+" recurring bookings created.");
    }
    private static OffsetDateTime parse(String text,String field){try{return OffsetDateTime.parse(text).withOffsetSameInstant(ZoneOffset.UTC);}catch(Exception ex){throw bad(field+" must be an ISO timestamp with a UTC offset.");}}
    private static void requireBooker(User user){if(user==null)throw new BookingService.BookingException(401,"Sign in first.");if(!Set.of("RESEARCHER_STUDENT","DEPARTMENT_HEAD").contains(user.role()))throw new BookingService.BookingException(403,"Only researchers/students and department heads may book.");}
    private static BookingService.BookingException bad(String message){return new BookingService.BookingException(400,message);}
    public record Request(Long equipmentId,String startTime,String endTime,String purpose,String frequency,int interval,List<Integer> weekdays,LocalDate untilDate){}
    public record Occurrence(OffsetDateTime start,OffsetDateTime end){}
}
