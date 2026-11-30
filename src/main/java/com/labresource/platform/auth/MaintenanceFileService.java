package com.labresource.platform.auth;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.sql.*;
import java.util.*;

@Service
public class MaintenanceFileService {
    private static final long MAX_SIZE=10L*1024*1024;
    private static final Set<String> CATEGORIES=Set.of("CALIBRATION_CERTIFICATE","EQUIPMENT_DOCUMENT","MAINTENANCE_REPORT");
    private final PostgresDatabase database;private final CloudStorageService storage;
    public MaintenanceFileService(PostgresDatabase database,CloudStorageService storage){this.database=database;this.storage=storage;}

    public Map<String,Object> upload(User user,boolean system,Long equipmentId,Long workOrderId,String category,MultipartFile file,Long replaceFileId){
        requireUser(user,system);String kind=category==null?"":category.trim().toUpperCase(Locale.ROOT);if(!CATEGORIES.contains(kind))throw bad("Category must be CALIBRATION_CERTIFICATE, EQUIPMENT_DOCUMENT or MAINTENANCE_REPORT.");if(equipmentId==null||equipmentId<1||file==null||file.isEmpty())throw bad("Equipment and a file are required.");if(file.getSize()>MAX_SIZE)throw bad("File is larger than the 10 MB limit.");String filename=safeFilename(file.getOriginalFilename());byte[] bytes;try{bytes=file.getBytes();}catch(IOException e){throw new BookingService.BookingException(400,"Could not read the uploaded file.");}String contentType=detectType(bytes,filename);
        try(Connection c=database.open()){
            authorizeUpload(c,user,equipmentId,workOrderId,kind);
            if(replaceFileId!=null){Map<String,Object> old=loadFile(c,replaceFileId);if(!Objects.equals(((Number)old.get("equipment_id")).longValue(),equipmentId)||!kind.equals(old.get("category")))throw forbidden("Replacement must match the existing file's equipment and category.");authorizeExisting(c,user,old);}
            String key="lab-resource/"+user.institutionId()+"/"+equipmentId+"/"+UUID.randomUUID()+"/"+filename;
            storage.put(key,bytes,contentType);
            long newId;
            try{c.setAutoCommit(false);try(PreparedStatement q=c.prepareStatement("INSERT INTO maintenance_files(equipment_id,work_order_id,category,object_key,original_filename,content_type,file_size,uploaded_by) VALUES(?,?,?,?,?,?,?,?) RETURNING id")){q.setLong(1,equipmentId);if(workOrderId==null)q.setNull(2,Types.BIGINT);else q.setLong(2,workOrderId);q.setString(3,kind);q.setString(4,key);q.setString(5,filename);q.setString(6,contentType);q.setLong(7,bytes.length);q.setLong(8,user.id());try(ResultSet r=q.executeQuery()){r.next();newId=r.getLong(1);}}c.commit();}
            catch(SQLException|RuntimeException e){try{c.rollback();}catch(SQLException ignored){}try{storage.delete(key);}catch(RuntimeException cleanup){System.err.println("Could not clean orphaned S3 upload "+key+": "+cleanup.getMessage());}if(e instanceof RuntimeException x)throw x;throw new IllegalStateException("Could not save uploaded file metadata.",e);}c.setAutoCommit(true);
            boolean cleanupPending=false;if(replaceFileId!=null){Map<String,Object> old=loadFile(c,replaceFileId);String oldKey=(String)old.get("object_key");try{markInactive(c,replaceFileId);try{storage.delete(oldKey);}catch(RuntimeException storageError){restoreActive(c,replaceFileId);cleanupPending=true;}if(!cleanupPending)deleteRow(c,replaceFileId);}catch(SQLException e){cleanupPending=true;}}
            Map<String,Object> result=publicFile(loadFile(c,newId));result.put("replacementCleanupPending",cleanupPending);result.put("viewUrl",presigned(newId,user,system));return result;
        }catch(SQLException e){throw new IllegalStateException("Could not store the uploaded file reference.",e);}
    }

    public List<Map<String,Object>> list(User user,boolean system,Long equipmentId,String category,Long workOrderId){requireUser(user,system);if(equipmentId==null||equipmentId<1)throw bad("Equipment id is required.");String kind=category==null||category.isBlank()?null:category.toUpperCase(Locale.ROOT);if(kind!=null&&!CATEGORIES.contains(kind))throw bad("File category is invalid.");if(workOrderId!=null&&workOrderId<1)throw bad("Work order id must be positive.");try(Connection c=database.open()){authorizeViewEquipment(c,user,equipmentId);String sql="SELECT id,equipment_id,work_order_id,category,original_filename,content_type,file_size,uploaded_by,created_at FROM maintenance_files WHERE equipment_id=? AND is_active=TRUE AND (?::text IS NULL OR category=?) AND (?::bigint IS NULL OR work_order_id=?) ORDER BY created_at DESC";try(PreparedStatement q=c.prepareStatement(sql)){q.setLong(1,equipmentId);q.setString(2,kind);q.setString(3,kind);q.setObject(4,workOrderId);q.setObject(5,workOrderId);try(ResultSet r=q.executeQuery()){List<Map<String,Object>> out=new ArrayList<>();while(r.next())out.add(publicFile(row(r)));return out;}}}catch(SQLException e){throw new IllegalStateException("Could not load equipment files.",e);}}

    public Map<String,Object> link(User user,boolean system,long fileId){requireUser(user,system);try(Connection c=database.open()){Map<String,Object> file=loadFile(c,fileId);if(!Boolean.TRUE.equals(file.get("is_active")))throw missing("File not found.");authorizeExisting(c,user,file);return Map.of("url",presigned(fileId,user,system),"expiresInSeconds",600,"filename",file.get("original_filename"));}catch(SQLException e){throw new IllegalStateException("Could not create the private file link.",e);}}

    public DownloadedFile downloadLocal(User user,boolean system,long fileId,long expires,String signature){
        requireUser(user,system);
        if(!storage.isLocal())throw missing("File not found.");
        if(!storage.isValidLocalLink(fileId,expires,signature))throw forbidden("This private file link is invalid or expired. Request a new link.");
        try(Connection c=database.open()){
            Map<String,Object> file=loadFile(c,fileId);
            if(!Boolean.TRUE.equals(file.get("is_active")))throw missing("File not found.");
            authorizeExisting(c,user,file);
            return new DownloadedFile((String)file.get("original_filename"),(String)file.get("content_type"),storage.readLocal((String)file.get("object_key")));
        }catch(SQLException e){throw new IllegalStateException("Could not retrieve the private file.",e);}
    }

    public record DownloadedFile(String filename,String contentType,byte[] bytes){}

    public void delete(User user,boolean system,long fileId){requireUser(user,system);try(Connection c=database.open()){Map<String,Object> file=loadFile(c,fileId);authorizeDelete(c,user,file);String key=(String)file.get("object_key");markInactive(c,fileId);try{storage.delete(key);}catch(RuntimeException e){restoreActive(c,fileId);throw e;}deleteRow(c,fileId);}catch(SQLException e){throw new IllegalStateException("Could not delete the file reference.",e);}}

    private void authorizeUpload(Connection c,User user,long equipment,Long orderId,String category)throws SQLException{long owner=owner(c,equipment);if(owner!=user.institutionId())throw forbidden("Files can only be uploaded for your institution's equipment.");if("EQUIPMENT_DOCUMENT".equals(category)){requireManager(user);if(orderId!=null)throw bad("Equipment manuals do not use a work order id.");return;}if(orderId==null)throw bad("A work order id is required for a calibration certificate or maintenance report.");Map<String,Object> order=workOrder(c,orderId);if(((Number)order.get("equipment_id")).longValue()!=equipment)throw bad("The work order does not belong to the selected equipment.");if(!canWorkOrder(user,order))throw forbidden("Only the Lab Manager or assigned technician can upload to this work order.");if("CALIBRATION_CERTIFICATE".equals(category)&&(!"CALIBRATION".equals(order.get("type"))||!"COMPLETED".equals(order.get("status"))))throw new BookingService.BookingException(409,"Calibration certificates can be uploaded after a calibration work order is completed.");}
    private void authorizeExisting(Connection c,User user,Map<String,Object> file)throws SQLException{long equipment=((Number)file.get("equipment_id")).longValue();if(owner(c,equipment)!=user.institutionId())throw forbidden("File belongs to another institution.");if("EQUIPMENT_DOCUMENT".equals(file.get("category")))return;Object order=file.get("work_order_id");if(order==null){if(Objects.equals(file.get("uploaded_by"),user.id()))return;throw forbidden("You cannot access this private file.");}if(!canWorkOrder(user,workOrder(c,((Number)order).longValue()))&&!Objects.equals(file.get("uploaded_by"),user.id()))throw forbidden("You cannot access this private file.");}
    private void authorizeDelete(Connection c,User user,Map<String,Object> file)throws SQLException{if(owner(c,((Number)file.get("equipment_id")).longValue())!=user.institutionId())throw forbidden("File belongs to another institution.");if(isManager(user)||Objects.equals(file.get("uploaded_by"),user.id()))return;throw forbidden("Only an institution manager or the uploader can delete this file.");}
    private void authorizeViewEquipment(Connection c,User user,long id)throws SQLException{if(owner(c,id)!=user.institutionId())throw forbidden("Equipment files are private to its institution.");}
    private boolean canWorkOrder(User user,Map<String,Object> order){return isManager(user)||"LAB_TECHNICIAN".equals(user.role())&&Objects.equals(order.get("assigned_to"),user.id());}
    private boolean isManager(User user){return Set.of("LAB_MANAGER","INSTITUTION_ADMIN").contains(user.role());}
    private void requireManager(User user){if(!isManager(user))throw forbidden("Only institution managers can upload equipment manuals.");}
    private void requireUser(User user,boolean system){if(system)throw forbidden("System administrators cannot access institution files.");if(user==null)throw new BookingService.BookingException(401,"Sign in to access files.");if(user.institutionId()==null)throw forbidden("Your account has no institution assignment.");}
    private long owner(Connection c,long id)throws SQLException{try(PreparedStatement q=c.prepareStatement("SELECT owner_institution_id FROM instruments WHERE id=?")){q.setLong(1,id);try(ResultSet r=q.executeQuery()){if(!r.next())throw missing("Equipment not found.");return r.getLong(1);}}}
    private Map<String,Object> workOrder(Connection c,long id)throws SQLException{try(PreparedStatement q=c.prepareStatement("SELECT id,equipment_id,type,status,assigned_to FROM maintenance_work_orders WHERE id=?")){q.setLong(1,id);try(ResultSet r=q.executeQuery()){if(!r.next())throw missing("Work order not found.");return row(r);}}}
    private Map<String,Object> loadFile(Connection c,long id)throws SQLException{try(PreparedStatement q=c.prepareStatement("SELECT * FROM maintenance_files WHERE id=?")){q.setLong(1,id);try(ResultSet r=q.executeQuery()){if(!r.next())throw missing("File not found.");return row(r);}}}
    private void markInactive(Connection c,long id)throws SQLException{try(PreparedStatement q=c.prepareStatement("UPDATE maintenance_files SET is_active=FALSE WHERE id=?")){q.setLong(1,id);q.executeUpdate();}}
    private void restoreActive(Connection c,long id){try(PreparedStatement q=c.prepareStatement("UPDATE maintenance_files SET is_active=TRUE WHERE id=?")){q.setLong(1,id);q.executeUpdate();}catch(SQLException ignored){}}
    private void deleteRow(Connection c,long id)throws SQLException{try(PreparedStatement q=c.prepareStatement("DELETE FROM maintenance_files WHERE id=?")){q.setLong(1,id);q.executeUpdate();}}
    private String presigned(long id,User user,boolean system){try(Connection c=database.open()){Map<String,Object> file=loadFile(c,id);authorizeExisting(c,user,file);return storage.viewUrl(id,(String)file.get("object_key"));}catch(SQLException e){throw new IllegalStateException("Could not read file metadata.",e);}}
    private Map<String,Object> publicFile(Map<String,Object> row){Map<String,Object> out=new LinkedHashMap<>();for(String key:List.of("id","equipment_id","work_order_id","category","original_filename","content_type","file_size","uploaded_by","created_at"))if(row.containsKey(key))out.put(key,row.get(key));return out;}
    private Map<String,Object> row(ResultSet r)throws SQLException{Map<String,Object> out=new LinkedHashMap<>();ResultSetMetaData md=r.getMetaData();for(int i=1;i<=md.getColumnCount();i++)out.put(md.getColumnLabel(i),r.getObject(i));return out;}
    private String safeFilename(String raw){String value=raw==null?"upload":raw.replace('\\','/');value=value.substring(value.lastIndexOf('/')+1).replaceAll("[^A-Za-z0-9._-]","_");if(value.isBlank()||value.length()>255)value="upload";return value;}
    private String detectType(byte[] bytes,String filename){String detected=null;if(bytes.length>=5&&bytes[0]=='%'&&bytes[1]=='P'&&bytes[2]=='D'&&bytes[3]=='F'&&bytes[4]=='-')detected="application/pdf";else if(bytes.length>=8&&(bytes[0]&255)==137&&bytes[1]=='P'&&bytes[2]=='N'&&bytes[3]=='G'&&(bytes[4]&255)==13&&(bytes[5]&255)==10&&(bytes[6]&255)==26&&(bytes[7]&255)==10)detected="image/png";else if(bytes.length>=3&&(bytes[0]&255)==255&&(bytes[1]&255)==216&&(bytes[2]&255)==255)detected="image/jpeg";String ext=filename.toLowerCase(Locale.ROOT);boolean match=detected!=null&&(detected.equals("application/pdf")&&ext.endsWith(".pdf")||detected.equals("image/png")&&ext.endsWith(".png")||detected.equals("image/jpeg")&&(ext.endsWith(".jpg")||ext.endsWith(".jpeg")));if(!match)throw bad("File extension and content must match a PDF, PNG or JPEG file.");return detected;}
    private BookingService.BookingException bad(String s){return new BookingService.BookingException(400,s);}private BookingService.BookingException forbidden(String s){return new BookingService.BookingException(403,s);}private BookingService.BookingException missing(String s){return new BookingService.BookingException(404,s);}
}
