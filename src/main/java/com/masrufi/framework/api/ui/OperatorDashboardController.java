package com.masrufi.framework.api.ui;

import java.net.URI;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Same-origin entrypoint redirecting {@code /} to {@code /dashboard/} using relative paths only.
 */
@Controller
public class OperatorDashboardController {

    private static final Resource DASHBOARD_HTML = new ClassPathResource("static/dashboard/index.html");

    @GetMapping("/")
    public ResponseEntity<Void> rootRedirect() {
        return ResponseEntity.status(HttpStatus.FOUND)
            .location(URI.create("/dashboard/"))
            .build();
    }

    @GetMapping("/dashboard")
    public ResponseEntity<Void> dashboardRedirect() {
        return ResponseEntity.status(HttpStatus.FOUND)
            .location(URI.create("/dashboard/"))
            .build();
    }

    @GetMapping(path = "/dashboard/", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<Resource> dashboardIndex() {
        return ResponseEntity.ok()
            .contentType(MediaType.TEXT_HTML)
            .body(DASHBOARD_HTML);
    }
}
