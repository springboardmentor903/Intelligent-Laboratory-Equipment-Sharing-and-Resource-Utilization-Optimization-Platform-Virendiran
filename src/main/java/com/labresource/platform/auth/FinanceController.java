package com.labresource.platform.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/finance")
public class FinanceController {
    private final FinanceService finance;
    public FinanceController(FinanceService finance){this.finance=finance;}
    private User user(HttpSession s){return s.getAttribute("authenticatedUser") instanceof User u?u:null;}
    private boolean system(HttpSession s){return Boolean.TRUE.equals(s.getAttribute("authenticatedAdmin"));}
    @GetMapping("/charges/my") public ResponseEntity<?> myCharges(@RequestParam(required=false) String type,@RequestParam(required=false) String keyword,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession s){return ResponseEntity.ok(finance.charges(user(s),system(s),"mine",type,null,keyword,from,to,page,size));}
    @GetMapping("/charges/institution") public ResponseEntity<?> charges(@RequestParam(required=false) String type,@RequestParam(required=false) Long departmentId,@RequestParam(required=false) String keyword,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession s){return ResponseEntity.ok(finance.charges(user(s),system(s),"institution",type,departmentId,keyword,from,to,page,size));}
    @GetMapping("/charges/department") public ResponseEntity<?> deptCharges(@RequestParam(required=false) String type,@RequestParam(required=false) String keyword,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession s){return ResponseEntity.ok(finance.charges(user(s),false,"department",type,null,keyword,from,to,page,size));}
    @GetMapping("/costs/equipment") public ResponseEntity<?> equipment(@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,HttpSession s){return ResponseEntity.ok(finance.equipmentCosts(user(s),system(s),from,to,page,size));}
    @GetMapping("/costs/departments") public ResponseEntity<?> allocation(@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,HttpSession s){return ResponseEntity.ok(finance.allocation(user(s),system(s),from,to));}
    @GetMapping("/budgets") public ResponseEntity<?> budgets(@RequestParam(required=false) Integer fiscalYear,HttpSession s){return ResponseEntity.ok(finance.budgets(user(s),fiscalYear==null?java.time.Year.now().getValue():fiscalYear));}
    public record BudgetRequest(long departmentId,int fiscalYear,BigDecimal amount){}
    @PutMapping("/budgets") public ResponseEntity<?> budget(@RequestBody BudgetRequest b,HttpSession s){if(b==null)throw new BookingService.BookingException(400,"Budget data required.");return ResponseEntity.ok(finance.saveBudget(user(s),b.departmentId(),b.fiscalYear(),b.amount()));}
    @GetMapping("/invoices") public ResponseEntity<?> invoices(HttpSession s){return ResponseEntity.ok(finance.invoices(user(s),system(s)));}
    @GetMapping("/invoices/{id}") public ResponseEntity<?> invoice(@PathVariable long id,HttpSession s){return ResponseEntity.ok(finance.invoiceDetail(user(s),system(s),id));}
    public record GenerateRequest(LocalDate from,LocalDate to,String type,BigDecimal taxRate){}
    @PostMapping("/invoices/generate") public ResponseEntity<?> generate(@RequestBody GenerateRequest b,HttpSession s){if(b==null)throw new BookingService.BookingException(400,"Invoice period required.");return ResponseEntity.ok(finance.generate(user(s),b.from(),b.to(),b.type(),b.taxRate()==null?finance.defaultTaxRate():b.taxRate()));}
    @PostMapping("/invoices/{id}/{action}") public ResponseEntity<?> invoiceAction(@PathVariable long id,@PathVariable String action,HttpSession s){return ResponseEntity.ok(finance.invoiceAction(user(s),system(s),id,action));}
    @GetMapping("/summary") public ResponseEntity<?> summary(@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,HttpSession s){return ResponseEntity.ok(finance.financialSummary(user(s),system(s),from,to));}
}
