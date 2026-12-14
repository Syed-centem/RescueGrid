package com.rescuegrid.service;

import com.rescuegrid.domain.User;
import com.rescuegrid.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class AuthService {

    private final UserRepository userRepo;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(UserRepository userRepo, PasswordEncoder passwordEncoder, JwtService jwtService) {
        this.userRepo = userRepo;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    public Map<String, Object> login(String username, String password) {
        User user = userRepo.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("Invalid credentials"));
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new IllegalArgumentException("Invalid credentials");
        }
        String token = jwtService.generateToken(
                user.getUsername(),
                user.getRole(),
                user.getHospitalId(),
                user.getAmbulanceId()
        );
        return Map.of(
                "token", token,
                "username", user.getUsername(),
                "role", user.getRole(),
                "fullName", user.getFullName(),
                "hospitalId", user.getHospitalId() == null ? 0L : user.getHospitalId(),
                "ambulanceId", user.getAmbulanceId() == null ? 0L : user.getAmbulanceId()
        );
    }
}
