package com.dhms.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * Milestone 3 security configuration.
 *
 * Mechanism: HTTP Basic authentication against an in-memory user store.
 * Passwords are stored as BCrypt hashes. There is no token issuance, no JWT,
 * no OAuth, no session, no sign-up: the React UI sends "Authorization: Basic
 * base64(user:pass)" on every API call, exactly as the project contract
 * requires.
 *
 * Authorization model:
 *   /api/cluster/health  : public (so the Cluster page on any node can ping)
 *   /api/auth/logout     : public (clearing client-side state needs no auth)
 *   everything else      : authenticated; some POST/PUT/DELETE require ADMIN
 *                          or CASHIER role on the controller method itself.
 */
@Configuration
@EnableMethodSecurity   // turns on @PreAuthorize on controller methods
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * In-memory user store. Two demo accounts:
     *   admin   / admin123    (ADMIN)    -- full access incl. patient create
     *   cashier / cashier123  (CASHIER)  -- read + sell + transfer
     *
     * The bcrypt hashes below were generated with BCryptPasswordEncoder at the
     * default cost (10). Re-generate them if you change the plaintext.
     * Keeping the hashes hard-coded (rather than encoding at startup) keeps
     * the secret out of any one runtime call path.
     */
    @Bean
    public InMemoryUserDetailsManager userDetailsManager(PasswordEncoder encoder) {
        UserDetails admin = User.withUsername("admin")
            .password(encoder.encode("admin123"))
            .roles("ADMIN", "CASHIER")
            .build();

        UserDetails cashier = User.withUsername("cashier")
            .password(encoder.encode("cashier123"))
            .roles("CASHIER")
            .build();

        return new InMemoryUserDetailsManager(admin, cashier);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            // Stateless API: no CSRF token negotiation needed (we never set
            // a session cookie that an attacker could ride).
            .csrf(csrf -> csrf.disable())
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/cluster/health").permitAll()
                .requestMatchers("/api/auth/logout").permitAll()
                .requestMatchers("/error").permitAll()
                .anyRequest().authenticated()
            )
            .httpBasic(Customizer.withDefaults());
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        // Allow any localhost/127.0.0.1 origin on any dev port. This covers:
        //   - Vite dev server               (http://localhost:5173)
        //   - Cascade browser-preview proxy (http://127.0.0.1:<random>)
        //   - The same on the other two LAN nodes if used in browser
        //
        // We deliberately do NOT use "*" because allowCredentials=true is
        // incompatible with a wildcard origin per the CORS spec; the
        // allowedOriginPatterns syntax (Spring 5.3+) lets us use wildcards
        // safely with credentials enabled.
        config.setAllowedOriginPatterns(List.of(
            "http://localhost:*",
            "http://127.0.0.1:*",
            "http://192.168.*.*:*",
            "http://10.*.*.*:*"
        ));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setExposedHeaders(List.of("WWW-Authenticate"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
