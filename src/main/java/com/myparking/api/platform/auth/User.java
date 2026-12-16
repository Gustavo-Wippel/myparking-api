package com.myparking.api.platform.auth;

import com.myparking.api.shared.id.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * O Usuário no autenticador (glossário: "Usuário"; ADR 0013): só o que serve para autenticar. O nome
 * e o Perfil ficam no banco de cada Empresa.
 *
 * <p>O id é atribuído pela aplicação ({@link UuidV7}), não gerado pelo Hibernate: é o mesmo id do
 * cadastro na Empresa, gravado antes deste (RN-19). Com o {@code @Version} nulo, o Spring Data sabe que
 * a entidade é nova mesmo com o id preenchido, e faz {@code persist} (um INSERT) em vez de {@code merge}
 * (um SELECT antes).
 */
@Entity
@Table(name = "app_user")
public class User {

    @Id
    private UUID id;

    /** Em minúsculas e sem espaços nas pontas (RN-01): veja {@link #normalizeEmail}. */
    @Column(nullable = false, updatable = false, length = 254)
    private String email;

    /** {@code {argon2}...}; nulo enquanto o Convite não é aceito. */
    @Column(name = "password_hash")
    private String passwordHash;

    @Column(name = "platform_admin", nullable = false, updatable = false)
    private boolean platformAdmin;

    @Version
    private Long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Exigido pelo JPA. Não use. */
    protected User() {
    }

    private User(String email, String passwordHash, boolean platformAdmin) {
        this.id = UuidV7.next();
        this.email = normalizeEmail(Objects.requireNonNull(email));
        this.passwordHash = passwordHash;
        this.platformAdmin = platformAdmin;
    }

    /** O Admin da plataforma (RN-18), já com a senha (o hash, nunca o texto). */
    public static User platformAdmin(String email, String passwordHash) {
        return new User(email, Objects.requireNonNull(passwordHash), true);
    }

    /**
     * Um Usuário convidado (RN-11): ainda sem senha, que ele mesmo define pelo link do Convite. O id vem
     * do cadastro na Empresa, gravado antes (RN-19), para os dois bancos falarem do mesmo Usuário.
     */
    public static User invited(UUID id, String email) {
        User user = new User(email, null, false);
        user.id = Objects.requireNonNull(id);
        return user;
    }

    /**
     * RN-01: o e-mail é comparado sem diferenciar maiúsculas. Normalizar ao gravar e ao buscar faz o
     * índice único simples valer como "sem diferenciar maiúsculas" (a CHECK do banco confere).
     * {@link Locale#ROOT}: com o locale do servidor, um "I" num servidor turco viraria "ı".
     */
    /** Grava a senha nova (o hash, nunca o texto). */
    public void changePassword(String newPasswordHash) {
        this.passwordHash = Objects.requireNonNull(newPasswordHash);
    }

    public static String normalizeEmail(String email) {
        return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    /** Vazio enquanto o Convite não é aceito. */
    public Optional<String> getPasswordHash() {
        return Optional.ofNullable(passwordHash);
    }

    public boolean isPlatformAdmin() {
        return platformAdmin;
    }
}
