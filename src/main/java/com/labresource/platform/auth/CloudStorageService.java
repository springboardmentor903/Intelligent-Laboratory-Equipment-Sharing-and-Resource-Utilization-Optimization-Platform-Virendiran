package com.labresource.platform.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.StringJoiner;
import java.util.SortedMap;
import java.util.TreeMap;

/** Private file storage for local demos and S3-compatible production buckets. */
@Service
public class CloudStorageService {
    private static final DateTimeFormatter AMZ = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final String provider;
    private final String bucket;
    private final String region;
    private final String accessKey;
    private final String secretKey;
    private final String sessionToken;
    private final String endpoint;
    private final Path localRoot;
    private final byte[] localSigningSecret;
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    public CloudStorageService(
            @Value("${app.storage.provider:local}") String provider,
            @Value("${app.storage.s3.bucket:}") String bucket,
            @Value("${app.storage.s3.region:ap-south-1}") String region,
            @Value("${app.storage.s3.access-key:}") String accessKey,
            @Value("${app.storage.s3.secret-key:}") String secretKey,
            @Value("${app.storage.s3.session-token:}") String sessionToken,
            @Value("${app.storage.s3.endpoint:}") String endpoint,
            @Value("${app.storage.local.directory:./uploads/private}") String localDirectory,
            @Value("${app.storage.local.signing-secret:}") String signingSecret) {
        this.provider = provider == null ? "local" : provider.trim().toLowerCase();
        this.bucket = bucket == null ? "" : bucket.trim();
        this.region = region == null || region.isBlank() ? "ap-south-1" : region.trim();
        this.accessKey = accessKey == null ? "" : accessKey.trim();
        this.secretKey = secretKey == null ? "" : secretKey;
        this.sessionToken = sessionToken == null ? "" : sessionToken;
        this.endpoint = endpoint == null ? "" : endpoint.trim();
        this.localRoot = Path.of(localDirectory == null || localDirectory.isBlank() ? "./uploads/private" : localDirectory)
                .toAbsolutePath().normalize();
        this.localSigningSecret = signingSecret == null || signingSecret.isBlank()
                ? newLocalSecret()
                : signingSecret.getBytes(StandardCharsets.UTF_8);
        if (!this.provider.equals("local") && !this.provider.equals("s3")) {
            throw new IllegalArgumentException("FILE_STORAGE_PROVIDER must be 'local' or 's3'.");
        }
    }

    public boolean isLocal() {
        return provider.equals("local");
    }

    public void put(String key, byte[] bytes, String contentType) {
        if (isLocal()) {
            Path destination = localPath(key);
            Path temporary = null;
            try {
                Files.createDirectories(destination.getParent());
                temporary = Files.createTempFile(destination.getParent(), ".upload-", ".tmp");
                Files.write(temporary, bytes);
                try {
                    Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temporary, destination);
                }
                return;
            } catch (Exception e) {
                throw new BookingService.BookingException(500, "Could not save the uploaded file to local private storage.");
            } finally {
                if (temporary != null) {
                    try { Files.deleteIfExists(temporary); } catch (Exception ignored) { }
                }
            }
        }
        URI uri = objectUri(key);
        Instant now = Instant.now();
        String date = AMZ.format(now), hash = hex(sha256(bytes)), host = uri.getAuthority();
        String tokenHeader = sessionToken.isBlank() ? "" : "x-amz-security-token:" + sessionToken + "\n";
        String signed = sessionToken.isBlank() ? "host;x-amz-content-sha256;x-amz-date" : "host;x-amz-content-sha256;x-amz-date;x-amz-security-token";
        String headers = "host:" + host + "\n" + "x-amz-content-sha256:" + hash + "\n" + "x-amz-date:" + date + "\n" + tokenHeader;
        String canonical = "PUT\n" + uri.getRawPath() + "\n\n" + headers + "\n" + signed + "\n" + hash;
        HttpRequest.Builder request = HttpRequest.newBuilder(uri).header("Content-Type", contentType)
                .header("x-amz-content-sha256", hash).header("x-amz-date", date)
                .header("Authorization", authorization(now, canonical, signed)).PUT(HttpRequest.BodyPublishers.ofByteArray(bytes));
        if (!sessionToken.isBlank()) request.header("x-amz-security-token", sessionToken);
        send(request.build(), "upload");
    }

    /** Returns either a session-protected local link or a ten-minute S3 presigned URL. */
    public String viewUrl(long fileId, String key) {
        if (isLocal()) {
            long expires = Instant.now().getEpochSecond() + 600;
            String signature = localSignature(fileId, expires);
            return "/api/maintenance/files/" + fileId + "/content?expires=" + expires + "&signature=" + signature;
        }
        return presignedS3Get(key);
    }

    public boolean isValidLocalLink(long fileId, long expires, String signature) {
        if (!isLocal() || signature == null || expires <= Instant.now().getEpochSecond()
                || expires > Instant.now().getEpochSecond() + 600) return false;
        byte[] expected = localSignature(fileId, expires).getBytes(StandardCharsets.US_ASCII);
        byte[] supplied = signature.getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, supplied);
    }

    public byte[] readLocal(String key) {
        if (!isLocal()) throw new BookingService.BookingException(404, "Local file was not found.");
        try {
            return Files.readAllBytes(localPath(key));
        } catch (java.nio.file.NoSuchFileException e) {
            throw new BookingService.BookingException(404, "Stored file was not found.");
        } catch (Exception e) {
            throw new BookingService.BookingException(500, "Could not retrieve the stored file.");
        }
    }

    public void delete(String key) {
        if (isLocal()) {
            try {
                Files.deleteIfExists(localPath(key));
                return;
            } catch (Exception e) {
                throw new BookingService.BookingException(500, "Could not delete the stored file.");
            }
        }
        URI uri = objectUri(key);
        Instant now = Instant.now();
        String date = AMZ.format(now), hash = hex(sha256(new byte[0])), host = uri.getAuthority();
        String tokenHeader = sessionToken.isBlank() ? "" : "x-amz-security-token:" + sessionToken + "\n";
        String signed = sessionToken.isBlank() ? "host;x-amz-content-sha256;x-amz-date" : "host;x-amz-content-sha256;x-amz-date;x-amz-security-token";
        String headers = "host:" + host + "\n" + "x-amz-content-sha256:" + hash + "\n" + "x-amz-date:" + date + "\n" + tokenHeader;
        String canonical = "DELETE\n" + uri.getRawPath() + "\n\n" + headers + "\n" + signed + "\n" + hash;
        HttpRequest.Builder request = HttpRequest.newBuilder(uri).header("x-amz-content-sha256", hash)
                .header("x-amz-date", date).header("Authorization", authorization(now, canonical, signed)).DELETE();
        if (!sessionToken.isBlank()) request.header("x-amz-security-token", sessionToken);
        send(request.build(), "delete");
    }

    private String presignedS3Get(String key) {
        Instant now = Instant.now();
        String date = AMZ.format(now), day = DAY.format(now), scope = day + "/" + region + "/s3/aws4_request";
        URI uri = objectUri(key);
        String host = uri.getAuthority();
        TreeMap<String, String> params = new TreeMap<>();
        params.put("X-Amz-Algorithm", "AWS4-HMAC-SHA256");
        params.put("X-Amz-Credential", accessKey + "/" + scope);
        params.put("X-Amz-Date", date);
        params.put("X-Amz-Expires", "600");
        params.put("X-Amz-SignedHeaders", "host");
        if (!sessionToken.isBlank()) params.put("X-Amz-Security-Token", sessionToken);
        String query = canonicalQuery(params);
        String canonical = "GET\n" + uri.getRawPath() + "\n" + query + "\nhost:" + host + "\n\nhost\nUNSIGNED-PAYLOAD";
        String stringToSign = "AWS4-HMAC-SHA256\n" + date + "\n" + scope + "\n"
                + hex(sha256(canonical.getBytes(StandardCharsets.UTF_8)));
        params.put("X-Amz-Signature", hex(hmac(signingKey(day), stringToSign)));
        return uri + "?" + canonicalQuery(params);
    }

    private Path localPath(String key) {
        Path resolved = localRoot.resolve(key.replace('\\', '/')).normalize();
        if (!resolved.startsWith(localRoot) || resolved.equals(localRoot)) {
            throw new BookingService.BookingException(400, "Invalid private file reference.");
        }
        return resolved;
    }

    private String localSignature(long fileId, long expires) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(localSigningSecret, fileId + ":" + expires));
    }

    private static byte[] newLocalSecret() {
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        return secret;
    }

    private URI objectUri(String key) {
        configuredS3();
        String base = endpoint.isBlank() ? "https://s3." + region + ".amazonaws.com" : endpoint.replaceAll("/$", "");
        URI uri = URI.create(base + "/" + encodePath(bucket) + "/" + encodePath(key));
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new BookingService.BookingException(503, "S3_ENDPOINT must use HTTPS for private file storage.");
        }
        return uri;
    }

    private void configuredS3() {
        if (bucket.isBlank() || accessKey.isBlank() || secretKey.isBlank()) {
            throw new BookingService.BookingException(503, "Private S3 storage is not configured. Set S3_BUCKET, AWS_ACCESS_KEY_ID and AWS_SECRET_ACCESS_KEY.");
        }
    }

    private String authorization(Instant now, String canonical, String signed) {
        String day = DAY.format(now), scope = day + "/" + region + "/s3/aws4_request";
        String toSign = "AWS4-HMAC-SHA256\n" + AMZ.format(now) + "\n" + scope + "\n"
                + hex(sha256(canonical.getBytes(StandardCharsets.UTF_8)));
        return "AWS4-HMAC-SHA256 Credential=" + accessKey + "/" + scope + ", SignedHeaders=" + signed
                + ", Signature=" + hex(hmac(signingKey(day), toSign));
    }

    private byte[] signingKey(String day) {
        return hmac(hmac(hmac(hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), day), region), "s3"), "aws4_request");
    }

    private byte[] hmac(byte[] key, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("Could not sign private storage request.", e);
        }
    }

    private byte[] sha256(byte[] value) {
        try { return MessageDigest.getInstance("SHA-256").digest(value); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    private String hex(byte[] bytes) { return HexFormat.of().formatHex(bytes); }

    private String encodePath(String raw) {
        StringBuilder out = new StringBuilder();
        for (String part : raw.split("/", -1)) {
            if (!out.isEmpty()) out.append('/');
            out.append(URLEncoder.encode(part, StandardCharsets.UTF_8).replace("+", "%20").replace("%7E", "~"));
        }
        return out.toString();
    }

    private String canonicalQuery(SortedMap<String, String> values) {
        StringJoiner join = new StringJoiner("&");
        values.forEach((key, value) -> join.add(encodeQuery(key) + "=" + encodeQuery(value)));
        return join.toString();
    }

    private String encodeQuery(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20").replace("%7E", "~");
    }

    private void send(HttpRequest request, String action) {
        try {
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new BookingService.BookingException(502, "Private cloud storage " + action + " failed (HTTP " + response.statusCode() + ").");
            }
        } catch (BookingService.BookingException e) {
            throw e;
        } catch (Exception e) {
            throw new BookingService.BookingException(502, "Private cloud storage " + action + " failed.");
        }
    }
}
