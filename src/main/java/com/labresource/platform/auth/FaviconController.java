package com.labresource.platform.auth;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class FaviconController {
    private static final String ICON = """
        <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">
          <rect width="64" height="64" rx="14" fill="#315f4b"/>
          <path d="M25 10h14M29 10v18L17 49a4 4 0 0 0 3.5 6h23a4 4 0 0 0 3.5-6L35 28V10M24 40h16M21 48h22" fill="none" stroke="#e3edc5" stroke-linecap="round" stroke-linejoin="round" stroke-width="4"/>
          <path d="M26 36h12l7 12H19z" fill="#9cab6a" opacity=".9"/>
        </svg>
        """;

    @GetMapping(value = "/favicon.ico", produces = MediaType.IMAGE_SVG_XML_VALUE)
    public ResponseEntity<String> favicon() {
        return ResponseEntity.ok().header("Cache-Control", "public, max-age=86400").body(ICON);
    }
}
