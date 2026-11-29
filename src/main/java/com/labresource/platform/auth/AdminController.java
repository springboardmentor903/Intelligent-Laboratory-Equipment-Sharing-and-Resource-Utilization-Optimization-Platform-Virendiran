package com.labresource.platform.auth;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import jakarta.servlet.http.HttpSession;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
public class AdminController {
    private final AuthService authService;
    private static final String SESSION_ADMIN = "authenticatedAdmin";
    // ADMIN_KEY is retained as an alias because earlier local setup commands used that name.
    private final String adminEmail = configuredValue("ADMIN_EMAIL");
    private final String adminPassword = firstConfiguredValue("ADMIN_PASSWORD", "ADMIN_KEY");

    public AdminController(AuthService authService) { this.authService = authService; }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody(required = false) AuthRequests.AdminLogin request, HttpSession session) {
        String email = request == null || request.getEmail() == null ? "" : request.getEmail().trim();
        String password = request == null || request.getPassword() == null ? "" : request.getPassword();
        if (adminEmail == null || adminEmail.isBlank() || adminPassword == null || adminPassword.isBlank()
            || !constantTimeEquals(adminEmail.trim(), email) || !constantTimeEquals(adminPassword, password)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Admin email or password is incorrect, or admin login is not configured."));
        }
        session.removeAttribute("authenticatedUser");
        session.setAttribute(SESSION_ADMIN, true);
        return ResponseEntity.ok(Map.of("message", "Admin signed in."));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpSession session) {
        session.removeAttribute(SESSION_ADMIN);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/session")
    public ResponseEntity<?> session(HttpSession session) {
        return authorized(session) ? ResponseEntity.ok(Map.of("authenticated", true))
            : ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("authenticated", false));
    }

    @GetMapping("/pending")
    public ResponseEntity<?> pending(HttpSession session) {
        if (!authorized(session)) return unauthorized();
        return ResponseEntity.ok(authService.pendingUsers());
    }

    @PostMapping("/users/{id}/approve")
    public ResponseEntity<?> approve(@PathVariable long id,
                                     HttpSession session) {
        if (!authorized(session)) return unauthorized();
        var approved = id < 1 ? java.util.Optional.<UserRepository.PendingUser>empty() : authService.approve(id);
        if (approved.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Pending account not found."));
        }
        return ResponseEntity.ok(Map.of("message", "Account approved.", "user", approved.get()));
    }

    @PostMapping("/institution-admins")
    public ResponseEntity<?> createInstitutionAdministrator(@RequestBody(required=false) AuthRequests.InstitutionAdminCreate request,HttpSession session) {
        if(!authorized(session))return unauthorized();
        User created=authService.createInstitutionAdministrator(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("message","Institution Administrator account created.","user",created));
    }

    private boolean authorized(HttpSession session) {
        return Boolean.TRUE.equals(session.getAttribute(SESSION_ADMIN));
    }

    private boolean constantTimeEquals(String expected, String supplied) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8));
    }

    private static String configuredValue(String name){String value=System.getenv(name);return value==null||value.isBlank()?null:value.trim();}
    private static String firstConfiguredValue(String preferred,String alias){String value=System.getenv(preferred);if(value==null||value.isBlank())value=System.getenv(alias);return value==null||value.isBlank()?null:value;}

    private ResponseEntity<AuthRequests.ErrorResponse> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
            .body(new AuthRequests.ErrorResponse("Admin session is required. Sign in with the configured admin credentials."));
    }
}
