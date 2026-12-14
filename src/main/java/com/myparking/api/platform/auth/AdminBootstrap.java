package com.myparking.api.platform.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * O primeiro Admin da plataforma (RF-14, RN-18): o problema do <i>bootstrap</i>. Para cadastrar
 * alguém é preciso estar logado, e para logar é preciso estar cadastrado; alguém tem de nascer por fora.
 *
 * <p>Na subida, se não existir nenhum Admin, cria um com {@code ADMIN_EMAIL} e {@code ADMIN_PASSWORD}.
 * A senha passa pelas mesmas regras de qualquer outra (RN-13). Sem as variáveis, ou com uma senha
 * fraca, a API <b>não sobe</b> (fail fast, como as chaves): uma plataforma sem Admin não teria como
 * cadastrar Empresas. Depois que o Admin existe, as variáveis são ignoradas e podem sair do ambiente;
 * trocar a senha é pelo próprio Admin (RF-04).
 *
 * <p>Roda antes dos outros {@link ApplicationRunner} ({@code HIGHEST_PRECEDENCE}): a migração das
 * Empresas e as Empresas de demonstração podem depender de já existir um Admin.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final UserRepository users;
    private final PasswordPolicy passwordPolicy;
    private final PasswordEncoder passwordEncoder;
    private final String email;
    private final String password;

    public AdminBootstrap(UserRepository users, PasswordPolicy passwordPolicy, PasswordEncoder passwordEncoder,
                          @Value("${myparking.admin.email:}") String email,
                          @Value("${myparking.admin.password:}") String password) {
        this.users = users;
        this.passwordPolicy = passwordPolicy;
        this.passwordEncoder = passwordEncoder;
        this.email = User.normalizeEmail(email);
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.existsByPlatformAdminTrue()) {
            log.debug("Admin da plataforma já existe; ADMIN_EMAIL e ADMIN_PASSWORD ignorados");
            return;
        }
        validate();
        if (users.existsByEmail(email)) {
            throw new IllegalStateException(
                    "ADMIN_EMAIL já pertence a um Usuário que não é Admin. Use outro e-mail para o Admin.");
        }
        try {
            User admin = users.save(User.platformAdmin(email, passwordEncoder.encode(password)));
            log.info("Admin da plataforma criado: id={}. ADMIN_PASSWORD pode sair do ambiente.", admin.getId());
        } catch (DataIntegrityViolationException e) {
            // Outra instância criou o mesmo Admin no mesmo instante (UNIQUE do e-mail).
            log.info("Admin da plataforma criado por outra instância");
        }
    }

    private void validate() {
        if (email == null || email.isEmpty() || !email.contains("@")) {
            throw new IllegalStateException("Nenhum Admin da plataforma existe, e ADMIN_EMAIL não está definido "
                    + "ou não é um e-mail. Defina ADMIN_EMAIL e ADMIN_PASSWORD para criar o primeiro (RN-18).");
        }
        List<String> problems = passwordPolicy.problems(password, email);
        if (!problems.isEmpty()) {
            // As regras quebradas, nunca a senha.
            throw new IllegalStateException("ADMIN_PASSWORD não atende às regras de senha: "
                    + String.join(" ", problems));
        }
    }
}
