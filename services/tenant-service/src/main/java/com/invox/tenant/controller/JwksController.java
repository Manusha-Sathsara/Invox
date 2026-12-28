package com.invox.tenant.controller;

import com.invox.tenant.security.WorkspaceTokenService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

@RestController
public class JwksController {

    private final WorkspaceTokenService workspaceTokenService;

    public JwksController(WorkspaceTokenService workspaceTokenService) {
        this.workspaceTokenService = workspaceTokenService;
    }

    @GetMapping(value = "/.well-known/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> jwks() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
                .body(workspaceTokenService.getPublicJwkSetJson());
    }
}
