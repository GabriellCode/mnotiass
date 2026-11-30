package com.mnotiass.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class AuthDtos {

    private AuthDtos() {}

    public record LoginRequest(
            @NotBlank(message = "Usuario obrigatorio")
            @Size(min = 3, max = 64)
            String username,

            @NotBlank(message = "Senha obrigatoria")
            @Size(min = 6, max = 128)
            String password
    ) {}

    public record RegisterRequest(
            @NotBlank
            @Size(min = 3, max = 64)
            @Pattern(regexp = "^[a-zA-Z0-9._-]+$", message = "Usuario aceita apenas letras, numeros e ._-")
            String username,

            @NotBlank
            @Size(min = 2, max = 128)
            String displayName,

            @NotBlank
            @Size(min = 8, max = 128, message = "Senha deve ter no minimo 8 caracteres")
            String password
    ) {}

    public record AuthResponse(
            String token,
            String tokenType,
            String username,
            String displayName,
            String role,
            long expiresInMs
    ) {}
}
