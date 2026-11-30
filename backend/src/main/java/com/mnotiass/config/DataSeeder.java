package com.mnotiass.config;

import com.mnotiass.domain.UserAccount;
import com.mnotiass.domain.UserRole;
import com.mnotiass.repository.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class DataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final UserAccountRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public DataSeeder(UserAccountRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(String... args) {
        seedUser("admin", "Administrador do Motor", "Admin@123", UserRole.ROLE_ADMIN);
        seedUser("operador", "Operador de Filas", "Oper@123", UserRole.ROLE_OPERATOR);
        seedUser("cliente1", "Cliente Integracao A", "Cli1@123", UserRole.ROLE_USER);
        seedUser("cliente2", "Cliente Integracao B", "Cli2@123", UserRole.ROLE_USER);
    }

    private void seedUser(String username, String displayName, String rawPassword, UserRole role) {
        if (!userRepository.existsByUsername(username)) {
            userRepository.save(new UserAccount(
                    username,
                    displayName,
                    passwordEncoder.encode(rawPassword),
                    role
            ));
            log.info("Seeded default user '{}' with role {}", username, role);
        }
    }
}
