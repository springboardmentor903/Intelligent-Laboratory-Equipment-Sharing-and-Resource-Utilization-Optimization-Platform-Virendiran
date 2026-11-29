package com.labresource.platform.auth;

import jakarta.mail.internet.MimeMessage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;

@Component
public class NotificationDeliveryWorker {
    private final PostgresDatabase database;
    private final NotificationsService service;
    private final ObjectProvider<JavaMailSender> mailSender;
    private final String smtpHost, smtpUser, smtpFrom, twilioSid, twilioToken, twilioFrom, fcmServiceAccount, fcmProjectId;
    private final ObjectMapper objectMapper;
    private volatile String firebaseAccessToken;
    private volatile Instant firebaseTokenExpiresAt = Instant.EPOCH;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

    public NotificationDeliveryWorker(PostgresDatabase database, NotificationsService service,
            ObjectProvider<JavaMailSender> mailSender,
            @Value("${app.notifications.smtp.host:}") String smtpHost,
            @Value("${app.notifications.smtp.username:}") String smtpUser,
            @Value("${app.notifications.smtp.from:}") String smtpFrom,
            @Value("${app.notifications.twilio.account-sid:}") String twilioSid,
            @Value("${app.notifications.twilio.auth-token:}") String twilioToken,
            @Value("${app.notifications.twilio.from:}") String twilioFrom,
            @Value("${app.notifications.firebase.service-account-base64:}") String fcmServiceAccount,
            @Value("${app.notifications.firebase.project-id:}") String fcmProjectId,
            ObjectMapper objectMapper) {
        this.database = database;
        this.service = service;
        this.mailSender = mailSender;
        this.smtpHost = smtpHost;
        this.smtpUser = smtpUser;
        this.smtpFrom = smtpFrom;
        this.twilioSid = twilioSid;
        this.twilioToken = twilioToken;
        this.twilioFrom = twilioFrom;
        this.fcmServiceAccount = fcmServiceAccount;
        this.fcmProjectId = fcmProjectId;
        this.objectMapper = objectMapper;
    }

    @Scheduled(fixedDelay = 2000, initialDelay = 5000)
    public void dispatch() {
        processOutbox();
        processPendingDeliveries();
    }

    private void processOutbox() {
        List<long[]> batch = new ArrayList<>();
        try (Connection c = database.open()) {
            c.setAutoCommit(false);
            try {
                String select = "SELECT o.notification_id,n.user_id FROM notification_outbox o "
                        + "JOIN notifications n ON n.id=o.notification_id WHERE o.status='PENDING' "
                        + "ORDER BY o.created_at LIMIT 30 FOR UPDATE OF o SKIP LOCKED";
                try (PreparedStatement q = c.prepareStatement(select); ResultSet r = q.executeQuery()) {
                    while (r.next()) batch.add(new long[]{r.getLong(1), r.getLong(2)});
                }
                for (long[] entry : batch) createDeliveryRows(c, entry[0], entry[1]);
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            System.err.println("NOTIFICATION_OUTBOX_FAILED " + e.getMessage());
            return;
        }
        for (long[] item : batch) service.publishCount(item[1]);
    }

    private void createDeliveryRows(Connection c, long notificationId, long userId) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO notification_preferences(user_id) VALUES(?) ON CONFLICT DO NOTHING")) {
            p.setLong(1, userId);
            p.executeUpdate();
        }
        String sql = "INSERT INTO notification_deliveries(notification_id,channel,status,last_error,sent_at) "
                + "SELECT ?,v.channel,v.status,v.reason,CASE WHEN v.status='SENT' THEN CURRENT_TIMESTAMP ELSE NULL END "
                + "FROM notification_preferences p JOIN users u ON u.id=p.user_id "
                + "CROSS JOIN LATERAL (SELECT 'IN_APP'::varchar channel,'SENT'::varchar status,NULL::text reason "
                + "UNION ALL SELECT 'EMAIL',CASE WHEN p.email_enabled THEN 'PENDING' ELSE 'SKIPPED' END,"
                + "CASE WHEN p.email_enabled THEN NULL ELSE 'Email notifications are disabled.' END "
                + "UNION ALL SELECT 'SMS',CASE WHEN p.sms_enabled AND NULLIF(u.phone,'') IS NOT NULL THEN 'PENDING' ELSE 'SKIPPED' END,"
                + "CASE WHEN NOT p.sms_enabled THEN 'SMS notifications are disabled.' WHEN NULLIF(u.phone,'') IS NULL THEN 'No registered phone number.' ELSE NULL END "
                + "UNION ALL SELECT 'PUSH',CASE WHEN p.push_enabled AND EXISTS(SELECT 1 FROM notification_devices d WHERE d.user_id=p.user_id) THEN 'PENDING' ELSE 'SKIPPED' END,"
                + "CASE WHEN NOT p.push_enabled THEN 'Push notifications are disabled.' WHEN NOT EXISTS(SELECT 1 FROM notification_devices d WHERE d.user_id=p.user_id) THEN 'No registered push device.' ELSE NULL END) v "
                + "WHERE p.user_id=? "
                + "ON CONFLICT(notification_id,channel) DO NOTHING";
        try (PreparedStatement p = c.prepareStatement(sql)) {
            p.setLong(1, notificationId);
            p.setLong(2, userId);
            p.executeUpdate();
        }
        try (PreparedStatement p = c.prepareStatement(
                "UPDATE notification_outbox SET status='PROCESSED',processed_at=CURRENT_TIMESTAMP,last_error=NULL WHERE notification_id=?")) {
            p.setLong(1, notificationId);
            p.executeUpdate();
        }
    }

    private void processPendingDeliveries() {
        List<Delivery> jobs = new ArrayList<>();
        try (Connection c = database.open()) {
            c.setAutoCommit(false);
            try {
                String sql = "SELECT d.id,d.notification_id,d.channel,n.user_id,n.title,n.message,n.reference_type,n.reference_id,u.email,u.phone "
                        + "FROM notification_deliveries d JOIN notifications n ON n.id=d.notification_id "
                        + "JOIN users u ON u.id=n.user_id WHERE d.status='PENDING' AND d.next_attempt_at<=CURRENT_TIMESTAMP "
                        + "AND d.attempts<3 AND d.channel<>'IN_APP' ORDER BY d.next_attempt_at,d.id LIMIT 20 FOR UPDATE OF d SKIP LOCKED";
                try (PreparedStatement q = c.prepareStatement(sql); ResultSet r = q.executeQuery()) {
                    while (r.next()) jobs.add(new Delivery(r.getLong(1), r.getLong(2), r.getString(3), r.getLong(4),
                            r.getString(5), r.getString(6), r.getString(7), r.getObject(8) == null ? null : r.getLong(8),
                            r.getString(9), r.getString(10)));
                }
                try (PreparedStatement p = c.prepareStatement(
                        "UPDATE notification_deliveries SET attempts=attempts+1,next_attempt_at=CURRENT_TIMESTAMP+INTERVAL '5 minutes',updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='PENDING'")) {
                    for (Delivery d : jobs) { p.setLong(1, d.id); p.addBatch(); }
                    p.executeBatch();
                }
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            System.err.println("NOTIFICATION_DELIVERY_CLAIM_FAILED " + e.getMessage());
            return;
        }
        for (Delivery d : jobs) {
            String failure = null;
            try {
                switch (d.channel) {
                    case "EMAIL" -> sendEmail(d.email, d.title, d.message, d.referenceType, d.referenceId);
                    case "SMS" -> sendSms(d.phone, d.title + ": " + d.message);
                    case "PUSH" -> sendPush(d);
                    default -> throw new IllegalStateException("Unsupported notification channel.");
                }
            } catch (Exception e) {
                failure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            finish(d, failure);
        }
    }

    private void finish(Delivery d, String failure) {
        String sql = "UPDATE notification_deliveries SET status=?,sent_at=CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE sent_at END,"
                + "last_error=?,updated_at=CURRENT_TIMESTAMP,next_attempt_at=CURRENT_TIMESTAMP+INTERVAL '5 minutes' WHERE id=?";
        try (Connection c = database.open(); PreparedStatement p = c.prepareStatement(sql)) {
            p.setString(1, failure == null ? "SENT" : "FAILED");
            p.setBoolean(2, failure == null);
            p.setString(3, failure);
            p.setLong(4, d.id);
            p.executeUpdate();
        } catch (SQLException e) {
            System.err.println("NOTIFICATION_DELIVERY_FINISH_FAILED id=" + d.id + " " + e.getMessage());
        }
    }

    @Scheduled(cron = "0 */5 * * * *")
    public void retryFailed() {
        try (Connection c = database.open(); PreparedStatement p = c.prepareStatement(
                "UPDATE notification_deliveries SET status='PENDING',next_attempt_at=CURRENT_TIMESTAMP,last_error=COALESCE(last_error,'Retry scheduled'),updated_at=CURRENT_TIMESTAMP WHERE status='FAILED' AND attempts<3")) {
            int count = p.executeUpdate();
            if (count > 0) System.out.println("NOTIFICATION_RETRIES_QUEUED count=" + count);
        } catch (SQLException e) {
            System.err.println("NOTIFICATION_RETRY_JOB_FAILED " + e.getMessage());
        }
    }

    @Scheduled(fixedDelay = 120000, initialDelay = 120000)
    public void pickUpUnqueued() {
        try (Connection c = database.open(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO notification_outbox(notification_id) SELECT n.id FROM notifications n WHERE n.created_at<CURRENT_TIMESTAMP-INTERVAL '2 minutes' AND NOT EXISTS(SELECT 1 FROM notification_deliveries d WHERE d.notification_id=n.id) ON CONFLICT DO NOTHING")) {
            p.executeUpdate();
        } catch (SQLException e) {
            System.err.println("NOTIFICATION_PICKUP_FAILED " + e.getMessage());
        }
    }

    private void sendEmail(String recipient, String title, String message, String refType, Long refId) throws Exception {
        if (blank(smtpHost) || blank(recipient)) throw new IllegalStateException("SMTP is not configured or recipient email is unavailable.");
        JavaMailSender sender = mailSender.getIfAvailable();
        if (sender == null) throw new IllegalStateException("JavaMailSender is unavailable; configure SMTP settings.");
        String from = blank(smtpFrom) ? smtpUser : smtpFrom;
        if (blank(from)) throw new IllegalStateException("Configure SMTP_FROM or SMTP_USERNAME as the sender address.");
        String link = referenceLink(refType, refId);
        String body = message + (link == null ? "" : "\n\nOpen in Lab Resource Platform: http://localhost:8080/workspace.html#" + link);
        MimeMessage mail = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(mail, false, "UTF-8");
        helper.setFrom(from);
        helper.setTo(recipient);
        helper.setSubject(title);
        helper.setText(body, false);
        sender.send(mail);
    }

    private void sendSms(String phone, String body) throws Exception {
        if (blank(phone)) throw new IllegalStateException("No registered phone number.");
        if (blank(twilioSid) || blank(twilioToken) || blank(twilioFrom)) throw new IllegalStateException("SMS provider is not configured.");
        String url = "https://api.twilio.com/2010-04-01/Accounts/" + twilioSid + "/Messages.json";
        String form = "To=" + enc(phone) + "&From=" + enc(twilioFrom) + "&Body=" + enc(body);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString((twilioSid + ":" + twilioToken).getBytes(StandardCharsets.UTF_8)))
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build();
        int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        if (status < 200 || status >= 300) throw new IOException("SMS provider returned HTTP " + status);
    }

    private void sendPush(Delivery d) throws Exception {
        if (blank(fcmServiceAccount)) throw new IllegalStateException("Firebase service account is not configured.");
        List<String> tokens = new ArrayList<>();
        try (Connection c = database.open(); PreparedStatement p = c.prepareStatement("SELECT device_token FROM notification_devices WHERE user_id=?")) {
            p.setLong(1, d.userId);
            try (ResultSet r = p.executeQuery()) { while (r.next()) tokens.add(r.getString(1)); }
        }
        if (tokens.isEmpty()) throw new IllegalStateException("No registered push device.");
        String project = fcmProjectId;
        if (blank(project)) project = serviceAccount().path("project_id").asString("");
        if (blank(project)) throw new IllegalStateException("Firebase project ID is not configured.");
        for (String token : tokens) {
            Map<String,Object> data = new LinkedHashMap<>();
            data.put("referenceType", Objects.toString(d.referenceType, ""));
            data.put("referenceId", Objects.toString(d.referenceId, ""));
            data.put("route", Objects.toString(referenceLink(d.referenceType, d.referenceId), "/notifications.html"));
            Map<String,Object> message = Map.of("token", token, "notification", Map.of("title", d.title, "body", d.message), "data", data);
            String payload = objectMapper.writeValueAsString(Map.of("message", message));
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://fcm.googleapis.com/v1/projects/" + project + "/messages:send"))
                    .timeout(Duration.ofSeconds(15)).header("Authorization", "Bearer " + firebaseAccessToken())
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(payload)).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300)
                throw new IOException("Firebase push provider returned HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    private JsonNode serviceAccount() throws Exception {
        return objectMapper.readTree(Base64.getDecoder().decode(fcmServiceAccount));
    }

    private synchronized String firebaseAccessToken() throws Exception {
        if (firebaseAccessToken != null && Instant.now().isBefore(firebaseTokenExpiresAt.minusSeconds(60))) return firebaseAccessToken;
        JsonNode account = serviceAccount();
        String email = account.path("client_email").asString("");
        String pem = account.path("private_key").asString("");
        if (blank(email) || blank(pem)) throw new IllegalStateException("Firebase service account JSON is missing client_email or private_key.");
        Instant now = Instant.now();
        String unsigned = base64Url(objectMapper.writeValueAsBytes(Map.of("alg", "RS256", "typ", "JWT"))) + "."
                + base64Url(objectMapper.writeValueAsBytes(Map.of("iss", email,
                        "scope", "https://www.googleapis.com/auth/firebase.messaging",
                        "aud", "https://oauth2.googleapis.com/token", "iat", now.getEpochSecond(),
                        "exp", now.plusSeconds(3600).getEpochSecond())));
        String key = pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "").replaceAll("\\s", "");
        var privateKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(key)));
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(privateKey);
        signer.update(unsigned.getBytes(StandardCharsets.US_ASCII));
        String assertion = unsigned + "." + base64Url(signer.sign());
        String form = "grant_type=" + enc("urn:ietf:params:oauth:grant-type:jwt-bearer") + "&assertion=" + enc(assertion);
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://oauth2.googleapis.com/token")).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) throw new IOException("Firebase OAuth returned HTTP " + response.statusCode());
        JsonNode result = objectMapper.readTree(response.body());
        firebaseAccessToken = result.path("access_token").asString("");
        if (blank(firebaseAccessToken)) throw new IOException("Firebase OAuth response did not contain an access token.");
        firebaseTokenExpiresAt = now.plusSeconds(Math.max(60, result.path("expires_in").asLong(3600)));
        return firebaseAccessToken;
    }

    private static String base64Url(byte[] bytes) { return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }

    private static String referenceLink(String type, Long id) {
        if (type == null || id == null) return null;
        return switch (type) {
            case "BOOKING" -> "/bookings.html?bookingId=" + id;
            case "WAITLIST" -> "/my-waitlist.html";
            case "MAINTENANCE" -> "/maintenance.html?workOrderId=" + id;
            case "EQUIPMENT" -> "/dashboard.html?equipmentId=" + id;
            case "SHARING_REQUEST" -> "/sharing.html?requestView=mine#requests";
            case "AGREEMENT" -> "/sharing.html#agreements";
            default -> null;
        };
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    private record Delivery(long id, long notificationId, String channel, long userId, String title, String message,
                            String referenceType, Long referenceId, String email, String phone) { }
}
