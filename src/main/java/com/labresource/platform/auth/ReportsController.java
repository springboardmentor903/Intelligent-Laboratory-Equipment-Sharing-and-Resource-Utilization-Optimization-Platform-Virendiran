package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@RestController
public class ReportsController {
    private final ReportsService reports;
    private final ReportExportService exports;
    private final FinanceService finance;
    public ReportsController(ReportsService reports,ReportExportService exports,FinanceService finance){this.reports=reports;this.exports=exports;this.finance=finance;}
    private User user(HttpSession s){return s.getAttribute("authenticatedUser") instanceof User u?u:null;}
    private boolean system(HttpSession s){return Boolean.TRUE.equals(s.getAttribute("authenticatedAdmin"));}
    @GetMapping("/api/reports") public ResponseEntity<?> list(HttpSession s){return ResponseEntity.ok(Map.of("items",reports.available(user(s),system(s))));}
    @GetMapping("/api/reports/{type}") public ResponseEntity<?> preview(@PathVariable String type,@RequestParam(required=false) Long institutionId,@RequestParam(required=false) Long departmentId,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,HttpSession s){return ResponseEntity.ok(reports.build(type,user(s),system(s),institutionId,departmentId,from,to,true));}
    @GetMapping("/api/reports/{type}/export") public ResponseEntity<?> export(@PathVariable String type,@RequestParam String format,@RequestParam(required=false) Long institutionId,@RequestParam(required=false) Long departmentId,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,HttpSession s){String f=format.trim().toLowerCase(Locale.ROOT);if(!List.of("pdf","xlsx").contains(f))throw new BookingService.BookingException(400,"Export format must be pdf or xlsx.");Map<String,Object> report=reports.build(type,user(s),system(s),institutionId,departmentId,from,to,false);Map<?,?> filters=(Map<?,?>)report.get("filters");String filename=String.join("_",Objects.toString(report.get("type"),"report"),"institution-"+filters.get("institutionId"),"department-"+Objects.toString(filters.get("departmentId"),"all"),Objects.toString(filters.get("from"),""),Objects.toString(filters.get("to"),""));filename=filename.replaceAll("[^A-Za-z0-9_-]","_")+"."+f;MediaType media=f.equals("pdf")?MediaType.APPLICATION_PDF:MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");if(f.equals("pdf")){try{return ResponseEntity.ok().contentType(media).header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\""+filename+"\"").header(HttpHeaders.CACHE_CONTROL,"no-store").body(exports.pdf(report));}catch(Exception e){throw new IllegalStateException("Could not export report.",e);}}StreamingResponseBody stream=output->{try{exports.writeExcel(report,output);}catch(Exception e){throw new java.io.IOException("Could not export report.",e);}};return ResponseEntity.ok().contentType(media).header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\""+filename+"\"").header(HttpHeaders.CACHE_CONTROL,"no-store").body(stream);}
    @GetMapping("/api/billing/invoices/{id}/pdf") public ResponseEntity<byte[]> invoicePdf(@PathVariable long id,HttpSession s){Map<String,Object> invoice=finance.invoiceDetail(user(s),system(s),id);try{byte[] data=exports.invoicePdf(invoice);String number=String.valueOf(invoice.get("invoice_number")).replaceAll("[^A-Za-z0-9_-]","_");return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"invoice-"+number+".pdf\"").header(HttpHeaders.CACHE_CONTROL,"no-store").body(data);}catch(Exception e){throw new IllegalStateException("Could not export invoice PDF.",e);}}
}
