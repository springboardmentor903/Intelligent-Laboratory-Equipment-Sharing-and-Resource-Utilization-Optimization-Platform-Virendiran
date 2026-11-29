package com.labresource.platform.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Private S3-compatible object storage implemented with AWS Signature V4. */
@Service
public class CloudStorageService {
    private final String provider,bucket,region,accessKey,secretKey,sessionToken,endpoint;
    private final HttpClient http=HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private static final DateTimeFormatter AMZ=DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DAY=DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    public CloudStorageService(@Value("${app.storage.provider:s3}")String provider,@Value("${app.storage.s3.bucket:}")String bucket,@Value("${app.storage.s3.region:ap-south-1}")String region,@Value("${app.storage.s3.access-key:}")String accessKey,@Value("${app.storage.s3.secret-key:}")String secretKey,@Value("${app.storage.s3.session-token:}")String sessionToken,@Value("${app.storage.s3.endpoint:}")String endpoint){this.provider=provider;this.bucket=bucket;this.region=region;this.accessKey=accessKey;this.secretKey=secretKey;this.sessionToken=sessionToken;this.endpoint=endpoint;}

    public void put(String key,byte[] bytes,String contentType){URI uri=objectUri(key);Instant now=Instant.now();String date=AMZ.format(now),hash=hex(sha256(bytes));String host=uri.getAuthority();String tokenHeader=sessionToken.isBlank()?"":"x-amz-security-token:"+sessionToken+"\n";String signed=sessionToken.isBlank()?"host;x-amz-content-sha256;x-amz-date":"host;x-amz-content-sha256;x-amz-date;x-amz-security-token";String headers="host:"+host+"\n"+"x-amz-content-sha256:"+hash+"\n"+"x-amz-date:"+date+"\n"+tokenHeader;String canonical="PUT\n"+uri.getRawPath()+"\n\n"+headers+"\n"+signed+"\n"+hash;String auth=authorization("PUT",now,canonical,signed);
        HttpRequest.Builder request=HttpRequest.newBuilder(uri).header("Content-Type",contentType).header("x-amz-content-sha256",hash).header("x-amz-date",date).header("Authorization",auth).PUT(HttpRequest.BodyPublishers.ofByteArray(bytes));if(!sessionToken.isBlank())request.header("x-amz-security-token",sessionToken);send(request.build(),"upload");
    }

    public String presignedGet(String key){Instant now=Instant.now();String date=AMZ.format(now),day=DAY.format(now),scope=day+"/"+region+"/s3/aws4_request",host=objectUri(key).getAuthority();TreeMap<String,String> params=new TreeMap<>();params.put("X-Amz-Algorithm","AWS4-HMAC-SHA256");params.put("X-Amz-Credential",accessKey+"/"+scope);params.put("X-Amz-Date",date);params.put("X-Amz-Expires","600");params.put("X-Amz-SignedHeaders","host");if(!sessionToken.isBlank())params.put("X-Amz-Security-Token",sessionToken);String query=canonicalQuery(params);String canonical="GET\n"+objectUri(key).getRawPath()+"\n"+query+"\nhost:"+host+"\n\nhost\nUNSIGNED-PAYLOAD";String stringToSign="AWS4-HMAC-SHA256\n"+date+"\n"+scope+"\n"+hex(sha256(canonical.getBytes(StandardCharsets.UTF_8)));params.put("X-Amz-Signature",hex(hmac(signingKey(day),stringToSign)));return objectUri(key)+"?"+canonicalQuery(params);}

    public void delete(String key){URI uri=objectUri(key);Instant now=Instant.now();String date=AMZ.format(now),hash=hex(sha256(new byte[0])),host=uri.getAuthority();String tokenHeader=sessionToken.isBlank()?"":"x-amz-security-token:"+sessionToken+"\n";String signed=sessionToken.isBlank()?"host;x-amz-content-sha256;x-amz-date":"host;x-amz-content-sha256;x-amz-date;x-amz-security-token";String headers="host:"+host+"\n"+"x-amz-content-sha256:"+hash+"\n"+"x-amz-date:"+date+"\n"+tokenHeader;String canonical="DELETE\n"+uri.getRawPath()+"\n\n"+headers+"\n"+signed+"\n"+hash;HttpRequest.Builder request=HttpRequest.newBuilder(uri).header("x-amz-content-sha256",hash).header("x-amz-date",date).header("Authorization",authorization("DELETE",now,canonical,signed)).DELETE();if(!sessionToken.isBlank())request.header("x-amz-security-token",sessionToken);send(request.build(),"delete");}

    private URI objectUri(String key){configured();String base=endpoint.isBlank()?"https://s3."+region+".amazonaws.com":endpoint.replaceAll("/$","");URI uri=URI.create(base+"/"+encodePath(bucket)+"/"+encodePath(key));if(!"https".equalsIgnoreCase(uri.getScheme()))throw new BookingService.BookingException(503,"S3_ENDPOINT must use HTTPS for private file storage.");return uri;}
    private void configured(){if(!"s3".equalsIgnoreCase(provider))throw new BookingService.BookingException(503,"Unsupported storage provider. Set FILE_STORAGE_PROVIDER=s3 or configure a compatible S3 endpoint.");if(bucket.isBlank()||accessKey.isBlank()||secretKey.isBlank())throw new BookingService.BookingException(503,"Private file storage is not configured. Set S3_BUCKET, AWS_ACCESS_KEY_ID and AWS_SECRET_ACCESS_KEY.");}
    private String authorization(String method,Instant now,String canonical,String signed){String day=DAY.format(now),scope=day+"/"+region+"/s3/aws4_request";String toSign="AWS4-HMAC-SHA256\n"+AMZ.format(now)+"\n"+scope+"\n"+hex(sha256(canonical.getBytes(StandardCharsets.UTF_8)));return "AWS4-HMAC-SHA256 Credential="+accessKey+"/"+scope+", SignedHeaders="+signed+", Signature="+hex(hmac(signingKey(day),toSign));}
    private byte[] signingKey(String day){return hmac(hmac(hmac(hmac(("AWS4"+secretKey).getBytes(StandardCharsets.UTF_8),day),region),"s3"),"aws4_request");}
    private byte[] hmac(byte[] key,String value){try{Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));}catch(Exception e){throw new IllegalStateException("Could not sign private storage request.",e);}}
    private byte[] sha256(byte[] value){try{return MessageDigest.getInstance("SHA-256").digest(value);}catch(Exception e){throw new IllegalStateException(e);}}
    private String hex(byte[] bytes){return HexFormat.of().formatHex(bytes);}
    private String encodePath(String raw){StringBuilder out=new StringBuilder();for(String part:raw.split("/",-1)){if(!out.isEmpty())out.append('/');out.append(URLEncoder.encode(part,StandardCharsets.UTF_8).replace("+","%20").replace("%7E","~"));}return out.toString();}
    private String canonicalQuery(SortedMap<String,String> values){StringJoiner join=new StringJoiner("&");values.forEach((k,v)->join.add(encodeQuery(k)+"="+encodeQuery(v)));return join.toString();}
    private String encodeQuery(String value){return URLEncoder.encode(value,StandardCharsets.UTF_8).replace("+","%20").replace("%7E","~");}
    private void send(HttpRequest request,String action){try{HttpResponse<Void> response=http.send(request,HttpResponse.BodyHandlers.discarding());if(response.statusCode()<200||response.statusCode()>=300)throw new BookingService.BookingException(502,"Private cloud storage "+action+" failed (HTTP "+response.statusCode()+").");}catch(BookingService.BookingException e){throw e;}catch(Exception e){throw new BookingService.BookingException(502,"Private cloud storage "+action+" failed: "+e.getMessage());}}
}
