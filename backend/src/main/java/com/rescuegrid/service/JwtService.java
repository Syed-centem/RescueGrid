package com.rescuegrid.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.AbstractDeserializer;
import io.jsonwebtoken.io.AbstractSerializer;
import io.jsonwebtoken.io.Deserializer;
import io.jsonwebtoken.io.Serializer;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.SecretKey;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Map;

@Service
public class JwtService {

    private final SecretKey signingKey;
    private final long expirationMs;
    private final Serializer<Map<String, ?>> jsonSerializer;
    private final Deserializer<Map<String, ?>> jsonDeserializer;

    public JwtService(
            @Value("${rescuegrid.jwt.secret}") String secret,
            @Value("${rescuegrid.jwt.expiration-ms:86400000}") long expirationMs,
            JsonMapper jsonMapper
    ) {
        this.signingKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expirationMs = expirationMs;
        this.jsonSerializer = new AbstractSerializer<>() {
            @Override
            protected void doSerialize(Map<String, ?> map, OutputStream out) throws Exception {
                jsonMapper.writeValue(out, map);
            }
        };
        this.jsonDeserializer = new AbstractDeserializer<>() {
            @Override
            protected Map<String, ?> doDeserialize(Reader reader) throws Exception {
                return jsonMapper.readValue(reader, new TypeReference<Map<String, Object>>() {});
            }
        };
    }

    public String generateToken(String username, String role, Long hospitalId, Long ambulanceId) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + expirationMs);
        var builder = Jwts.builder()
                .json(jsonSerializer)
                .subject(username)
                .claim("role", role)
                .issuedAt(now)
                .expiration(expiry)
                .signWith(signingKey);
        if (hospitalId != null) {
            builder.claim("hospitalId", hospitalId);
        }
        if (ambulanceId != null) {
            builder.claim("ambulanceId", ambulanceId);
        }
        return builder.compact();
    }

    public Claims parseClaims(String token) {
        return Jwts.parser()
                .json(jsonDeserializer)
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
