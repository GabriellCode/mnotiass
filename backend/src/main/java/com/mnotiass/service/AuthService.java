package com.mnotiass.service;

import com.mnotiass.config.AppProperties;
import com.mnotiass.domain.UserAccount;
import com.mnotiass.domain.UserRole;
import com.mnotiass.repository.UserAccountRepository;
import com.mnotiass.security.JwtService;
import com.mnotiass.web.dto.AuthDtos;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthService {

    private final UserAccountRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AppProperties props;
    private final SecurityAuditService auditService;

    public AuthService(
            UserAccountRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            AppProperties props,
            SecurityAuditService auditService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.props = props;
        this.auditService = auditService;
    }

    public AuthDtos.AuthResponse login(AuthDtos.LoginRequest request, String sourceIp) {
        UserAccount user = userRepository.findByUsername(request.username().trim())
                .orElse(null);

        if (user == null || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            auditService.record(
                    "AUTH_FAILURE",
                    "WARN",
                    request.username(),
                    sourceIp,
                    "/api/auth/login",
                    "Credenciais invalidas"
            );
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuario ou senha invalidos");
        }

        String token = jwtService.generateToken(user);
        return new AuthDtos.AuthResponse(
                token,
                "Bearer",
                user.getUsername(),
                user.getDisplayName(),
                user.getRole().name(),
                props.getJwt().getExpirationMs()
        );
    }

    public AuthDtos.AuthResponse register(AuthDtos.RegisterRequest request) {
        String normalized = request.username().trim().toLowerCase();
        if (userRepository.existsByUsername(normalized)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Nome de usuario ja cadastrado");
        }
        UserAccount created = userRepository.save(new UserAccount(
                normalized,
                request.displayName().trim(),
                passwordEncoder.encode(request.password()),
                UserRole.ROLE_USER
        ));
        String token = jwtService.generateToken(created);
        return new AuthDtos.AuthResponse(
                token,
                "Bearer",
                created.getUsername(),
                created.getDisplayName(),
                created.getRole().name(),
                props.getJwt().getExpirationMs()
        );
    }
}
