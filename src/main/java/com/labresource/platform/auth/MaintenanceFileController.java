package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@RestController
@RequestMapping("/api/maintenance/files")
public class MaintenanceFileController {
    private final MaintenanceFileService files;
    public MaintenanceFileController(MaintenanceFileService files){this.files=files;}

    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> upload(@RequestParam Long equipmentId,@RequestParam(required=false) Long workOrderId,@RequestParam String category,@RequestParam MultipartFile file,@RequestParam(required=false) Long replaceFileId,HttpSession session){return ResponseEntity.status(HttpStatus.CREATED).body(files.upload(user(session),system(session),equipmentId,workOrderId,category,file,replaceFileId));}
    @GetMapping
    public ResponseEntity<?> list(@RequestParam Long equipmentId,@RequestParam(required=false) String category,@RequestParam(required=false) Long workOrderId,HttpSession session){return ResponseEntity.ok(Map.of("items",files.list(user(session),system(session),equipmentId,category,workOrderId)));}
    @GetMapping("/{id}/link")
    public ResponseEntity<?> link(@PathVariable long id,HttpSession session){return ResponseEntity.ok(files.link(user(session),system(session),id));}
    @GetMapping("/{id}/content")
    public ResponseEntity<byte[]> content(@PathVariable long id,@RequestParam long expires,@RequestParam String signature,HttpSession session){
        MaintenanceFileService.DownloadedFile file=files.downloadLocal(user(session),system(session),id,expires,signature);
        HttpHeaders headers=new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(file.contentType()));
        headers.setContentDisposition(ContentDisposition.inline().filename(file.filename()).build());
        headers.setCacheControl("private, no-store, max-age=0");
        headers.set("X-Content-Type-Options","nosniff");
        return new ResponseEntity<>(file.bytes(),headers,HttpStatus.OK);
    }
    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable long id,HttpSession session){files.delete(user(session),system(session),id);return ResponseEntity.noContent().build();}
    private User user(HttpSession s){return s.getAttribute("authenticatedUser") instanceof User u?u:null;}
    private boolean system(HttpSession s){return Boolean.TRUE.equals(s.getAttribute("authenticatedAdmin"));}
}
