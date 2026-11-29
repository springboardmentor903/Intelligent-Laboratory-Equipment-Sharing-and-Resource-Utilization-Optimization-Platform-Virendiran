package com.labresource.platform.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;

import java.sql.*;
import java.time.*;
import java.util.*;

@Service
public class WaitlistService {
    private static final Set<String> ACTIVE=Set.of("WAITING","OFFERED");
    private final PostgresDatabase database;
    private final BookingService bookings;
    private final EquipmentStatusBroadcaster broadcaster;
    private final int offerMinutes;

    public WaitlistService(PostgresDatabase database,BookingService bookings,EquipmentStatusBroadcaster broadcaster,@Value("${app.waitlist.offer-minutes:60}") int offerMinutes){this.database=database;this.bookings=bookings;this.broadcaster=broadcaster;this.offerMinutes=Math.max(1,offerMinutes);}

    public Map<String,Object> join(User user,long equipmentId,String startValue,String endValue,SharingService sharing){
        requireBooker(user);OffsetDateTime start=parse(startValue,"startTime"),end=parse(endValue,"endTime");validateWindow(start,end);
        try(Connection c=database.open()){c.setAutoCommit(false);try{
            String equipmentStatus;try(PreparedStatement p=c.prepareStatement("SELECT status FROM instruments WHERE id=? FOR UPDATE")){p.setLong(1,equipmentId);try(ResultSet r=p.executeQuery()){if(!r.next())throw new BookingService.BookingException(404,"Equipment not found.");equipmentStatus=r.getString(1);}}
            if(!Set.of("AVAILABLE","BOOKED").contains(equipmentStatus.toUpperCase(Locale.ROOT)))throw new BookingService.BookingException(400,"This equipment is not bookable in its current status.");
            sharing.validateExternalBooking(c,user,equipmentId,start,end);
            if(!bookings.conflicts(c,equipmentId,start,end,null,null))throw new BookingService.BookingException(400,"This time slot is available. Book it directly instead of joining the waitlist.");
            try(PreparedStatement p=c.prepareStatement("SELECT 1 FROM equipment_waitlist WHERE instrument_id=? AND user_id=? AND status IN ('WAITING','OFFERED') AND requested_start<? AND requested_end>? LIMIT 1")){p.setLong(1,equipmentId);p.setLong(2,user.id());p.setObject(3,end);p.setObject(4,start);try(ResultSet r=p.executeQuery()){if(r.next())throw new BookingService.BookingException(409,"You already have an active waitlist entry overlapping this time.");}}
            long id;try(PreparedStatement p=c.prepareStatement("INSERT INTO equipment_waitlist(instrument_id,user_id,requested_start,requested_end,status) VALUES(?,?,?,?,'WAITING') RETURNING id")){p.setLong(1,equipmentId);p.setLong(2,user.id());p.setObject(3,start);p.setObject(4,end);try(ResultSet r=p.executeQuery()){r.next();id=r.getLong(1);}}
            int position=position(c,id,equipmentId,start,end);c.commit();Map<String,Object> result=new LinkedHashMap<>();result.put("waitlistId",id);result.put("status","WAITING");result.put("queuePosition",position);result.put("message","You joined the waitlist.");return result;
        }catch(SQLException|RuntimeException e){c.rollback();throw e;}}
        catch(SQLException e){throw new IllegalStateException("Could not join the waitlist.",e);}
    }

    public Map<String,Object> mine(User user,String status,int page,int size){requireBooker(user);int safePage=Math.max(0,page),safeSize=Math.min(100,Math.max(1,size));String normalized=status==null||status.isBlank()?null:status.trim().toUpperCase(Locale.ROOT);if(normalized!=null&&!Set.of("WAITING","OFFERED","ACCEPTED","DECLINED","EXPIRED","CANCELLED").contains(normalized))throw new BookingService.BookingException(400,"Unknown waitlist status.");String filter=normalized==null?"":" AND w.status=?";
        String select="SELECT w.id,w.instrument_id,i.name,w.requested_start,w.requested_end,w.status,w.created_at,w.notification_at,w.offer_expires_at,CASE WHEN w.status='WAITING' THEN (SELECT COUNT(*)+1 FROM equipment_waitlist q WHERE q.instrument_id=w.instrument_id AND q.status='WAITING' AND q.requested_start<w.requested_end AND q.requested_end>w.requested_start AND (q.created_at<w.created_at OR (q.created_at=w.created_at AND q.id<w.id))) ELSE NULL END,CASE WHEN w.status='OFFERED' THEN GREATEST(0,FLOOR(EXTRACT(EPOCH FROM (w.offer_expires_at-CURRENT_TIMESTAMP))))::bigint ELSE NULL END FROM equipment_waitlist w JOIN instruments i ON i.id=w.instrument_id WHERE w.user_id=?"+filter+" ORDER BY CASE WHEN w.status='OFFERED' THEN 0 ELSE 1 END,w.created_at DESC LIMIT ? OFFSET ?";
        try(Connection c=database.open();PreparedStatement p=c.prepareStatement(select)){int n=1;p.setLong(n++,user.id());if(normalized!=null)p.setString(n++,normalized);p.setInt(n++,safeSize);p.setLong(n,(long)safePage*safeSize);List<Map<String,Object>> items=new ArrayList<>();try(ResultSet r=p.executeQuery()){while(r.next()){Map<String,Object> row=new LinkedHashMap<>();row.put("id",r.getLong(1));row.put("equipmentId",r.getLong(2));row.put("equipmentName",r.getString(3));row.put("requestedStart",r.getObject(4,OffsetDateTime.class));row.put("requestedEnd",r.getObject(5,OffsetDateTime.class));row.put("status",r.getString(6));row.put("createdAt",r.getObject(7,OffsetDateTime.class));row.put("notificationAt",r.getObject(8,OffsetDateTime.class));row.put("offerExpiresAt",r.getObject(9,OffsetDateTime.class));row.put("queuePosition",r.getObject(10));row.put("remainingSeconds",r.getObject(11));items.add(row);}}
            String countSql="SELECT COUNT(*) FROM equipment_waitlist WHERE user_id=?"+filter;long total;try(PreparedStatement count=c.prepareStatement(countSql)){count.setLong(1,user.id());if(normalized!=null)count.setString(2,normalized);try(ResultSet r=count.executeQuery()){r.next();total=r.getLong(1);}}
            return Map.of("items",items,"page",safePage,"size",safeSize,"totalItems",total,"totalPages",(int)Math.ceil(total/(double)safeSize));
        }catch(SQLException e){throw new IllegalStateException("Could not load waitlist entries.",e);}
    }

    public Map<String,Object> accept(User user,long id,String purpose){requireBooker(user);String clean=purpose==null?"":purpose.trim();if(clean.isEmpty()||clean.length()>500)throw new BookingService.BookingException(400,"Booking purpose is required and must not exceed 500 characters.");long equipmentId;Booking booking;
        try(Connection c=database.open()){c.setAutoCommit(false);try{
            equipmentId=lockEquipmentForEntry(c,id,user.id());WaitEntry entry=lockEntry(c,id,user.id());if(!"OFFERED".equals(entry.status))throw new BookingService.BookingException(409,"This waitlist entry no longer has an active offer.");if(entry.expires==null||!entry.expires.isAfter(OffsetDateTime.now(ZoneOffset.UTC)))throw new BookingService.BookingException(409,"This waitlist offer has expired.");if(!entry.start.isAfter(OffsetDateTime.now(ZoneOffset.UTC)))throw new BookingService.BookingException(409,"The requested time has already started.");
            BookingRequests.Create request=new BookingRequests.Create(entry.equipmentId,entry.start.toString(),entry.end.toString(),clean);booking=bookings.createInTransaction(c,user,request,id,"Created from waitlist offer",null);
            try(PreparedStatement p=c.prepareStatement("UPDATE equipment_waitlist SET status='ACCEPTED' WHERE id=? AND user_id=? AND status='OFFERED' AND offer_expires_at>CURRENT_TIMESTAMP")){p.setLong(1,id);p.setLong(2,user.id());if(p.executeUpdate()!=1)throw new BookingService.BookingException(409,"The waitlist offer expired before it could be accepted.");}
            c.commit();
        }catch(SQLException|RuntimeException e){c.rollback();throw e;}}
        catch(SQLException e){throw new IllegalStateException("Could not accept the waitlist offer.",e);}
        broadcaster.publish(equipmentId);Map<String,Object> result=new LinkedHashMap<>();result.put("waitlistId",id);result.put("status","ACCEPTED");result.put("booking",booking);result.put("message","Waitlist offer accepted; booking created as "+booking.status()+".");return result;
    }

    public Map<String,Object> decline(User user,long id){return transition(user,id,"DECLINED",true);}
    public Map<String,Object> cancel(User user,long id){return transition(user,id,"CANCELLED",false);}
    private Map<String,Object> transition(User user,long id,String next,boolean offeredOnly){requireBooker(user);long equipmentId;OffsetDateTime start=null,end=null;boolean release=false;
        try(Connection c=database.open()){c.setAutoCommit(false);try{equipmentId=lockEquipmentForEntry(c,id,user.id());WaitEntry entry=lockEntry(c,id,user.id());if(offeredOnly&&!"OFFERED".equals(entry.status))throw new BookingService.BookingException(409,"Only an offered entry can be declined.");if(!offeredOnly&&!ACTIVE.contains(entry.status))throw new BookingService.BookingException(409,"Only waiting or offered entries can be cancelled.");release="OFFERED".equals(entry.status);start=entry.start;end=entry.end;try(PreparedStatement p=c.prepareStatement("UPDATE equipment_waitlist SET status=? WHERE id=? AND user_id=? AND status=?")){p.setString(1,next);p.setLong(2,id);p.setLong(3,user.id());p.setString(4,entry.status);if(p.executeUpdate()!=1)throw new BookingService.BookingException(409,"The waitlist entry changed; refresh and try again.");}c.commit();}
            catch(SQLException|RuntimeException e){c.rollback();throw e;}}
        catch(SQLException e){throw new IllegalStateException("Could not update the waitlist entry.",e);}
        if(release){broadcaster.publish(equipmentId);publishReleased(equipmentId,start,end);}return Map.of("waitlistId",id,"status",next,"message",next.equals("DECLINED")?"Offer declined.":"You left the waitlist.");
    }

    @Scheduled(fixedDelay=60_000,initialDelay=15_000)
    public void expireOffers(){List<Long> ids=new ArrayList<>();try(Connection c=database.open();PreparedStatement p=c.prepareStatement("SELECT id FROM equipment_waitlist WHERE (status='OFFERED' AND offer_expires_at<=CURRENT_TIMESTAMP) OR (status='WAITING' AND requested_start<=CURRENT_TIMESTAMP) ORDER BY id LIMIT 200" );ResultSet r=p.executeQuery()){while(r.next())ids.add(r.getLong(1));}catch(SQLException e){throw new IllegalStateException("Could not list expired waitlist entries.",e);}for(long id:ids)expireOne(id);}
    private void expireOne(long id){long equipmentId;OffsetDateTime start,end;boolean release;
        try(Connection c=database.open()){c.setAutoCommit(false);try{try(PreparedStatement lookup=c.prepareStatement("SELECT instrument_id FROM equipment_waitlist WHERE id=?")){lookup.setLong(1,id);try(ResultSet r=lookup.executeQuery()){if(!r.next()){c.rollback();return;}equipmentId=r.getLong(1);}}try(PreparedStatement lock=c.prepareStatement("SELECT id FROM instruments WHERE id=? FOR UPDATE")){lock.setLong(1,equipmentId);try(ResultSet r=lock.executeQuery()){if(!r.next()){c.rollback();return;}}}WaitEntry entry;try(PreparedStatement p=c.prepareStatement("SELECT requested_start,requested_end,status,offer_expires_at FROM equipment_waitlist WHERE id=? FOR UPDATE")){p.setLong(1,id);try(ResultSet r=p.executeQuery()){if(!r.next()){c.rollback();return;}OffsetDateTime offer=r.getObject(4,OffsetDateTime.class);entry=new WaitEntry(equipmentId,r.getObject(1,OffsetDateTime.class),r.getObject(2,OffsetDateTime.class),r.getString(3),offer);}}release="OFFERED".equals(entry.status)&&entry.expires!=null&&!entry.expires.isAfter(OffsetDateTime.now(ZoneOffset.UTC));boolean waitingExpired="WAITING".equals(entry.status)&&!entry.start.isAfter(OffsetDateTime.now(ZoneOffset.UTC));if(!release&&!waitingExpired){c.rollback();return;}start=entry.start;end=entry.end;try(PreparedStatement p=c.prepareStatement("UPDATE equipment_waitlist SET status='EXPIRED' WHERE id=? AND status=?")){p.setLong(1,id);p.setString(2,entry.status);if(p.executeUpdate()!=1){c.rollback();return;}}c.commit();}
            catch(SQLException|RuntimeException e){c.rollback();throw e;}}
        catch(SQLException e){throw new IllegalStateException("Could not expire waitlist entry.",e);}if(release){broadcaster.publish(equipmentId);publishReleased(equipmentId,start,end);}
    }

    @EventListener
    public void onReleasedTime(TimeReleasedEvent event){offerReleased(event.equipmentId(),event.startTime(),event.endTime());}
    private void offerReleased(long equipmentId,OffsetDateTime releasedStart,OffsetDateTime releasedEnd){if(releasedStart==null||releasedEnd==null||!releasedEnd.isAfter(releasedStart))return;
        try(Connection c=database.open()){c.setAutoCommit(false);try{String equipmentStatus;try(PreparedStatement lock=c.prepareStatement("SELECT status FROM instruments WHERE id=? FOR UPDATE")){lock.setLong(1,equipmentId);try(ResultSet r=lock.executeQuery()){if(!r.next()){c.rollback();return;}equipmentStatus=r.getString(1);}}if(!"AVAILABLE".equalsIgnoreCase(equipmentStatus)){c.rollback();return;}List<Candidate> candidates=new ArrayList<>();try(PreparedStatement p=c.prepareStatement("SELECT id,user_id,requested_start,requested_end FROM equipment_waitlist WHERE instrument_id=? AND status='WAITING' AND requested_start>=? AND requested_end<=? ORDER BY created_at,id FOR UPDATE SKIP LOCKED")){p.setLong(1,equipmentId);p.setObject(2,releasedStart);p.setObject(3,releasedEnd);try(ResultSet r=p.executeQuery()){while(r.next())candidates.add(new Candidate(r.getLong(1),r.getLong(2),r.getObject(3,OffsetDateTime.class),r.getObject(4,OffsetDateTime.class)));}}
                for(Candidate candidate:candidates){if(!candidate.start.isAfter(OffsetDateTime.now(ZoneOffset.UTC)))continue;if(bookings.conflicts(c,equipmentId,candidate.start,candidate.end,null,candidate.id))continue;try(PreparedStatement p=c.prepareStatement("UPDATE equipment_waitlist SET status='OFFERED',notification_at=CURRENT_TIMESTAMP,offer_expires_at=LEAST(CURRENT_TIMESTAMP+(? * INTERVAL '1 minute'),requested_start) WHERE id=? AND status='WAITING'")){p.setInt(1,offerMinutes);p.setLong(2,candidate.id);p.executeUpdate();}}
                c.commit();
            }catch(SQLException|RuntimeException e){c.rollback();throw e;}}
        catch(SQLException e){throw new IllegalStateException("Could not generate waitlist offers.",e);}broadcaster.publish(equipmentId);
    }
    private void publishReleased(long equipmentId,OffsetDateTime start,OffsetDateTime end){if(start!=null&&end!=null)onReleasedTime(new TimeReleasedEvent(equipmentId,start,end));}
    private int position(Connection c,long id,long equipment,OffsetDateTime start,OffsetDateTime end)throws SQLException{try(PreparedStatement p=c.prepareStatement("SELECT COUNT(*)+1 FROM equipment_waitlist q JOIN equipment_waitlist w ON w.id=? WHERE q.instrument_id=? AND q.status='WAITING' AND q.id<>w.id AND q.requested_start<w.requested_end AND q.requested_end>w.requested_start AND (q.created_at<w.created_at OR (q.created_at=w.created_at AND q.id<w.id))")){p.setLong(1,id);p.setLong(2,equipment);try(ResultSet r=p.executeQuery()){r.next();return r.getInt(1);}}}
    private long lockEquipmentForEntry(Connection c,long id,long user)throws SQLException{try(PreparedStatement p=c.prepareStatement("SELECT instrument_id FROM equipment_waitlist WHERE id=? AND user_id=?")){p.setLong(1,id);p.setLong(2,user);try(ResultSet r=p.executeQuery()){if(!r.next())throw new BookingService.BookingException(404,"Waitlist entry not found.");long equipment=r.getLong(1);try(PreparedStatement lock=c.prepareStatement("SELECT id FROM instruments WHERE id=? FOR UPDATE")){lock.setLong(1,equipment);try(ResultSet locked=lock.executeQuery()){if(!locked.next())throw new BookingService.BookingException(404,"Equipment not found.");}}return equipment;}}}
    private WaitEntry lockEntry(Connection c,long id,long user)throws SQLException{try(PreparedStatement p=c.prepareStatement("SELECT instrument_id,requested_start,requested_end,status,offer_expires_at FROM equipment_waitlist WHERE id=? AND user_id=? FOR UPDATE")){p.setLong(1,id);p.setLong(2,user);try(ResultSet r=p.executeQuery()){if(!r.next())throw new BookingService.BookingException(404,"Waitlist entry not found.");return new WaitEntry(r.getLong(1),r.getObject(2,OffsetDateTime.class),r.getObject(3,OffsetDateTime.class),r.getString(4),r.getObject(5,OffsetDateTime.class));}}}
    private void requireBooker(User user){if(user==null)throw new BookingService.BookingException(401,"Sign in to use the waitlist.");if(!Set.of("RESEARCHER_STUDENT","DEPARTMENT_HEAD").contains(user.role()))throw new BookingService.BookingException(403,"Only Researchers/Students and Department Heads may use the waitlist.");}
    private void validateWindow(OffsetDateTime start,OffsetDateTime end){if(!start.isAfter(OffsetDateTime.now(ZoneOffset.UTC)))throw new BookingService.BookingException(400,"Requested start time must be in the future.");if(!end.isAfter(start))throw new BookingService.BookingException(400,"Requested end time must be after its start.");if(Duration.between(start,end).compareTo(Duration.ofHours(8))>0)throw new BookingService.BookingException(400,"Requested duration cannot exceed 8 hours.");}
    private OffsetDateTime parse(String text,String field){try{return OffsetDateTime.parse(text).withOffsetSameInstant(ZoneOffset.UTC);}catch(Exception e){throw new BookingService.BookingException(400,field+" must be an ISO-8601 timestamp with a UTC offset.");}}
    private record WaitEntry(long equipmentId,OffsetDateTime start,OffsetDateTime end,String status,OffsetDateTime expires){}
    private record Candidate(long id,long userId,OffsetDateTime start,OffsetDateTime end){}
}
