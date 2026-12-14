package com.rescuegrid.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(List.of("*"));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthenticationFilter jwtFilter) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/ws/**", "/api/auth/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/sos", "/api/sos/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/sos/**", "/api/map/**", "/api/events/**", "/api/internals/**", "/api/hospitals", "/api/dispatch/state").permitAll()
                        .requestMatchers("/api/map/load-region", "/api/map/edges/**").hasAnyRole("DISPATCHER", "SYSTEM_ADMIN")
                        .requestMatchers("/api/dispatch/**").hasAnyRole("DISPATCHER", "SYSTEM_ADMIN")
                        .requestMatchers("/api/telemetry/**").hasAnyRole("PARAMEDIC", "DISPATCHER", "SYSTEM_ADMIN")
                        .requestMatchers("/api/responder/**").hasAnyRole("PARAMEDIC", "DISPATCHER", "SYSTEM_ADMIN")
                        .requestMatchers("/api/hospitals/**").hasAnyRole("HOSPITAL_ADMIN", "DISPATCHER", "SYSTEM_ADMIN")
                        .anyRequest().authenticated()
                )
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
