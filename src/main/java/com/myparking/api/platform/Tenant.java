package com.myparking.api.platform;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Empresa contratante (glossário: "Empresa"; no código, tenant).
 *
 * <p>É a raiz do agregado que inclui o histórico de status: toda mudança de status passa por
 * {@link #changeStatus}, que registra a linha de histórico. Salvar o Tenant salva o histórico
 * junto (cascade). As transições de negócio (ativar, suspender, reativar...) chegam nas tarefas
 * que as usam (T2.5 e T4.1), seguindo o diagrama do ADR 0006.
 */
@Entity
@Table(name = "tenant")
public class Tenant {

    /** UUID v7: começa com um timestamp, então ids novos vão para o fim do índice. */
    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    /** Imutável (RN-12): {@code updatable = false} faz o Hibernate nunca incluí-lo num UPDATE. */
    @Column(nullable = false, updatable = false, length = 45)
    private String slug;

    @Column(nullable = false, length = 150)
    private String name;

    /** Sem máscara, em maiúsculas; numérico ou alfanumérico (RN-11). */
    @Column(nullable = false, length = 14)
    private String cnpj;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TenantStatus status;

    @Column(name = "db_host", nullable = false)
    private String dbHost;

    @Column(name = "db_port", nullable = false)
    private int dbPort;

    /** Derivado do slug e gravado uma única vez no provisionamento (ADR 0003). */
    @Column(name = "db_name", nullable = false, updatable = false, length = 63)
    private String dbName;

    @Column(name = "db_username", nullable = false, updatable = false, length = 63)
    private String dbUsername;

    /** Nonce + texto cifrado (AES-GCM, T2.1). Nulo até o provisionamento gerar a senha. */
    @Column(name = "db_password_encrypted")
    private byte[] dbPasswordEncrypted;

    /**
     * Travamento otimista: o Hibernate gera {@code UPDATE ... SET version = v+1 WHERE id = ? AND
     * version = v}. Se outra transação mudou a linha antes, nenhuma linha é afetada e ele lança
     * uma exceção em vez de sobrescrever em silêncio (RN-10).
     */
    @Version
    private Long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * Lado "um" da relação; quem tem a chave estrangeira é o histórico ({@code mappedBy}).
     * PERSIST e MERGE: uma linha nova acrescentada aqui é inserida quando o Tenant é salvo.
     * Sem REMOVE: histórico não se apaga.
     */
    @OneToMany(mappedBy = "tenant", cascade = {CascadeType.PERSIST, CascadeType.MERGE})
    @OrderBy("changedAt, id") // id (UUID v7, cresce com o tempo) desempata duas mudanças no mesmo instante
    private List<TenantStatusHistory> statusHistory = new ArrayList<>();

    /** Quem muda o status quando é a própria API (fim do provisionamento, interrupção): ninguém. */
    public static final UUID SYSTEM = null;

    /** Exigido pelo JPA (o Hibernate instancia via reflexão ao ler do banco). Não use. */
    protected Tenant() {
    }

    /**
     * Cadastra uma Empresa nova, que nasce em {@link TenantStatus#PROVISIONING} com a primeira
     * linha de histórico. As validações de slug, CNPJ e nomes do banco ficam na T2.2.
     *
     * @param createdBy o Admin que cadastrou; {@link #SYSTEM} nas Empresas de demonstração do dev
     */
    public Tenant(String slug, String name, String cnpj,
                  String dbHost, int dbPort, String dbName, String dbUsername, UUID createdBy) {
        this.slug = slug;
        this.name = name;
        this.cnpj = cnpj;
        this.dbHost = dbHost;
        this.dbPort = dbPort;
        this.dbName = dbName;
        this.dbUsername = dbUsername;
        changeStatus(TenantStatus.PROVISIONING, null, createdBy);
    }

    /**
     * O banco ficou pronto: guarda a senha (já criptografada) e passa a {@code ACTIVE}. A senha só
     * existe numa Empresa provisionada: preenchida significa "o banco aceita esta senha".
     */
    public void activate(byte[] encryptedDbPassword) {
        requireStatus(TenantStatus.ACTIVE, TenantStatus.PROVISIONING);
        this.dbPasswordEncrypted = encryptedDbPassword;
        changeStatus(TenantStatus.ACTIVE, null, SYSTEM);
    }

    /**
     * O provisionamento falhou, ou foi interrompido (a API caiu no meio, T2.6): {@code FAILED},
     * com o motivo no histórico (ADR 0006).
     */
    public void fail(String reason) {
        requireStatus(TenantStatus.FAILED, TenantStatus.PROVISIONING);
        changeStatus(TenantStatus.FAILED, reason, SYSTEM);
    }

    /**
     * Reprocessar (T2.6): {@code FAILED → PROVISIONING}, o caminho de volta do diagrama. O
     * provisionamento roda de novo do início e reaproveita o que já existe (passos idempotentes).
     */
    public void restartProvisioning(UUID changedBy) {
        requireStatus(TenantStatus.PROVISIONING, TenantStatus.FAILED);
        changeStatus(TenantStatus.PROVISIONING, null, changedBy);
    }

    /**
     * Suspender (T4.1, RF-06): a Empresa para de ser atendida, e os dados dela ficam guardados no
     * banco (RN-02). De {@code ACTIVE}, ou de {@code FAILED} para desistir de uma Empresa cujo
     * provisionamento falhou (ADR 0006). O motivo é obrigatório (RN-13): o DTO já recusa com 400,
     * e esta é a última barreira, caso outro caminho chame este método.
     */
    public void suspend(String reason, UUID changedBy) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Toda suspensão exige um motivo (RN-13)");
        }
        requireStatus(TenantStatus.SUSPENDED, TenantStatus.ACTIVE, TenantStatus.FAILED);
        changeStatus(TenantStatus.SUSPENDED, reason, changedBy);
    }

    /**
     * Reativar (T4.1): volta a ser atendida, com os mesmos dados de antes (RN-07). Só uma Empresa
     * que JÁ FUNCIONOU pode voltar (decisão a da T4.1, complemento do ADR 0006): uma que foi
     * suspensa depois de falhar nunca teve banco pronto, e suspendê-la foi desistir dela.
     */
    public void reactivate(String reason, UUID changedBy) {
        requireStatus(TenantStatus.ACTIVE, TenantStatus.SUSPENDED);
        if (dbPasswordEncrypted == null) {
            throw new TenantStatusConflictException("Esta Empresa nunca foi provisionada (foi suspensa "
                    + "depois de falhar) e não pode ser reativada.");
        }
        changeStatus(TenantStatus.ACTIVE, reason, changedBy);
    }

    /**
     * Transições fechadas (ADR 0006). Fora do diagrama: {@link TenantStatusConflictException},
     * que não conhece HTTP; o handler global a responde como 409 TENANT_STATUS_CONFLICT.
     */
    private void requireStatus(TenantStatus target, TenantStatus... allowed) {
        if (!Arrays.asList(allowed).contains(status)) {
            String expected = Arrays.stream(allowed).map(Enum::name).collect(Collectors.joining(" ou "));
            throw new TenantStatusConflictException("Transição de status não permitida: "
                    + status + " -> " + target + ". Esta operação exige uma Empresa " + expected + ".");
        }
    }

    /**
     * Único ponto que altera o status: garante que toda mudança gere histórico, com quem a pediu
     * (RF-13 da análise 003): o Admin nas transições que ele pede, e {@link #SYSTEM} (nulo) nas que a
     * própria API faz, como o fim do provisionamento.
     */
    private void changeStatus(TenantStatus newStatus, String reason, UUID changedBy) {
        statusHistory.add(new TenantStatusHistory(this, this.status, newStatus, reason, changedBy));
        this.status = newStatus;
    }

    public UUID getId() {
        return id;
    }

    public String getSlug() {
        return slug;
    }

    public String getName() {
        return name;
    }

    public String getCnpj() {
        return cnpj;
    }

    public TenantStatus getStatus() {
        return status;
    }

    public String getDbHost() {
        return dbHost;
    }

    public int getDbPort() {
        return dbPort;
    }

    public String getDbName() {
        return dbName;
    }

    public String getDbUsername() {
        return dbUsername;
    }

    public byte[] getDbPasswordEncrypted() {
        return dbPasswordEncrypted;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** Somente leitura: o histórico só cresce por {@link #changeStatus}. */
    public List<TenantStatusHistory> getStatusHistory() {
        return Collections.unmodifiableList(statusHistory);
    }
}
