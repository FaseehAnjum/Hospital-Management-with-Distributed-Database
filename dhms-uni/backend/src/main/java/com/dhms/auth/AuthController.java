package com.dhms.auth;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tiny auth surface, deliberately stateless.
 *
 *   GET  /api/auth/me      -- echoes the authenticated principal so the
 *                             React Login page can validate credentials and
 *                             cache them in localStorage as a Basic header.
 *
 *   POST /api/auth/logout  -- no server-side session to destroy (we are
 *                             stateless), so this is essentially a "the
 *                             frontend cleared its credentials" hint. We
 *                             still expose it to keep the frontend code
 *                             symmetric with login.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    @GetMapping("/me")
    public Map<String, Object> me(Authentication auth) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", auth.getName());
        List<String> roles = auth.getAuthorities().stream()
            .map(GrantedAuthority::getAuthority)
            .toList();
        body.put("roles", roles);
        return body;
    }

    @PostMapping("/logout")
    public Map<String, Object> logout() {
        return Map.of("status", "ok");
    }
}
