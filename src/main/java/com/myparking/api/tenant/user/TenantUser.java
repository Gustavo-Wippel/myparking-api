package com.myparking.api.tenant.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * O cadastro de um Usuário no banco da Empresa (ADR 0013): nome, Perfil e se está ativo. O id é o mesmo
 * do Usuário no autenticador.
 */
@Entity
@Table(name = "tenant_user")
public class TenantUser {

    @Id
    private UUID id;

    @Column(nullable = false, length = 100)
    private String name;

    /** Já normalizado (minúsculas, sem espaços nas pontas) por quem cria. */
    @Column(nullable = false, updatable = false, length = 254)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TenantRole role;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "platform_admin", nullable = false, updatable = false)
    private boolean platformAdmin;

    @Version
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * O último login nesta Empresa (T6.2, ADR 0014). Somente leitura na entidade: o login o grava com um
     * UPDATE direto ({@link TenantUserRepository#recordLogin}), sem passar pelo {@code version}. Assim um
     * login não conflita com uma mudança de Perfil feita no mesmo instante.
     */
    @Column(name = "last_login_at", insertable = false, updatable = false)
    private Instant lastLoginAt;

    /** Exigido pelo JPA. Não use. */
    protected TenantUser() {
    }

    /** Um cadastro novo e ativo. */
    public TenantUser(UUID id, String name, String email, TenantRole role, Instant now) {
        this.id = Objects.requireNonNull(id);
        this.name = Objects.requireNonNull(name).strip();
        this.email = Objects.requireNonNull(email);
        this.role = Objects.requireNonNull(role);
        this.active = true;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** O nome com que o Admin aparece numa Empresa (RN-16: as ações dele aparecem como feitas pelo Admin). */
    public static final String PLATFORM_ADMIN_NAME = "Admin da plataforma";

    /**
     * O cadastro do Admin numa Empresa, criado na primeira vez que ele entra nela (RN-16): age como
     * Gestor, e {@code platform_admin} o marca para a lista e para as proteções da T6.2.
     */
    public static TenantUser platformAdmin(UUID adminId, String email, Instant now) {
        TenantUser admin = new TenantUser(adminId, PLATFORM_ADMIN_NAME, email, TenantRole.MANAGER, now);
        admin.platformAdmin = true;
        return admin;
    }

    /**
     * Reaproveita a sobra de um cadastro que falhou no meio (RN-11): o id continua o mesmo, e o nome e o
     * Perfil passam a ser os do pedido novo.
     */
    public void reuse(String name, TenantRole role, Instant now) {
        this.name = Objects.requireNonNull(name).strip();
        this.role = Objects.requireNonNull(role);
        this.active = true;
        this.updatedAt = now;
    }

    /** O Perfil muda no lugar (RN-10, D14): o Vínculo é o cargo. */
    public void changeRole(TenantRole role, Instant now) {
        this.role = Objects.requireNonNull(role);
        this.updatedAt = now;
    }

    /**
     * O Vínculo foi revogado (RN-19): o cadastro fica, inativo, porque as Estadias apontam para ele; nunca é
     * apagado.
     */
    public void deactivate(Instant now) {
        this.active = false;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getEmail() {
        return email;
    }

    public TenantRole getRole() {
        return role;
    }

    public boolean isActive() {
        return active;
    }

    /** Nulo para quem ainda não entrou nesta Empresa. */
    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public boolean isPlatformAdmin() {
        return platformAdmin;
    }
}
