package com.myparking.api.platform;

import com.myparking.api.platform.dto.CreateTenantRequest;
import com.myparking.api.shared.error.ApiException;
import com.myparking.api.tenancy.TenantDatabaseNames;
import com.myparking.api.tenancy.crypto.CredentialCipher;
import com.myparking.api.tenancy.provisioning.PasswordGenerator;
import com.myparking.api.tenancy.provisioning.ProvisioningProperties;
import com.myparking.api.tenancy.provisioning.TenantDatabaseProvisioner;
import com.myparking.api.tenancy.provisioning.TenantProvisioningException;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Cadastra uma Empresa e provisiona o banco dela, de forma síncrona (análise 001, D13); reprocessa
 * as que falharam e recupera as interrompidas (T2.6).
 *
 * <p><b>Três etapas, duas transações</b> (decisão 1a da T2.5b):
 * <pre>
 * [tx1: INSERT PROVISIONING → COMMIT] → provisiona (segundos, sem transação) → [tx2: ACTIVE ou FAILED → COMMIT]
 * </pre>
 * <ul>
 *   <li>A tx1 confirma o PROVISIONING antes de qualquer banco existir. Numa corrida entre duas
 *       requisições, a constraint barra a segunda AQUI, antes de ela criar qualquer banco.</li>
 *   <li>O provisionamento roda sem transação: nenhuma conexão do pool do autenticador fica presa
 *       enquanto o outro servidor trabalha.</li>
 *   <li>A tx2 grava o resultado. Se o provisionamento falhou, o FAILED e o motivo ficam gravados,
 *       algo impossível numa transação única, que desfaria tudo no rollback.</li>
 * </ul>
 *
 * <p><b>{@link TransactionTemplate}, e não {@code @Transactional}</b> (decisão 2a): o
 * {@code @Transactional} funciona por um proxy em volta do bean. Um método chamando outro da
 * MESMA classe não passa pelo proxy, e a anotação é ignorada em silêncio (<i>self-invocation</i>).
 * Com o template, as fronteiras ficam explícitas aqui, onde importam.
 */
@Service
public class TenantProvisioningService {

    private static final Logger log = LoggerFactory.getLogger(TenantProvisioningService.class);

    /**
     * Log de auditoria: um logger com nome próprio, para poder ser filtrado, roteado ou retido à
     * parte. Os campos estruturados (addKeyValue) viram campos pesquisáveis no formato ECS.
     */
    private static final Logger audit = LoggerFactory.getLogger("audit");

    /** Constraint → mensagem. Só as de duplicidade viram 409; qualquer outra violação é bug (500). */
    private static final Map<String, String> DUPLICATE_CONSTRAINTS = Map.of(
            "uk_tenant_slug", "Já existe uma Empresa com este slug.",
            "uk_tenant_cnpj", "Já existe uma Empresa com este CNPJ.");

    private static final int MAX_REASON_LENGTH = 500; // tamanho da coluna reason

    private final TenantRepository repository;
    private final TransactionTemplate transaction;
    private final TenantDatabaseProvisioner provisioner;
    private final PasswordGenerator passwordGenerator;
    private final CredentialCipher cipher;
    private final ProvisioningProperties provisioning;

    public TenantProvisioningService(TenantRepository repository,
                                     @Qualifier("authTransactionManager") PlatformTransactionManager transactionManager,
                                     TenantDatabaseProvisioner provisioner,
                                     PasswordGenerator passwordGenerator,
                                     CredentialCipher cipher,
                                     ProvisioningProperties provisioning) {
        this.repository = repository;
        this.transaction = new TransactionTemplate(transactionManager);
        this.provisioner = provisioner;
        this.passwordGenerator = passwordGenerator;
        this.cipher = cipher;
        this.provisioning = provisioning;
    }

    /**
     * Devolve a Empresa como terminou: ACTIVE ou FAILED (decisão 3a: o cadastro existe nos dois
     * casos, e quem chama olha o status). Duplicado: 409 TENANT_ALREADY_EXISTS, sem criar nada.
     */
    public Tenant create(CreateTenantRequest request) {
        // Etapa 1: tx1. Grava PROVISIONING e confirma.
        Tenant registered = register(request);
        auditTransition(registered, null, null);
        return provisionAndRecord(registered);
    }

    /**
     * Reprocessa uma Empresa FAILED (T2.6, RF-06): tx1 FAILED → PROVISIONING e, depois, as mesmas
     * etapas 2 e 3 do cadastro. Os passos do provisionador são idempotentes: reaproveitam o login e
     * o banco que já existirem, e o login recebe uma senha nova.
     *
     * <p>Fora de FAILED: 409 TENANT_STATUS_CONFLICT (a entidade recusa). Dois reprocessamentos
     * simultâneos: os dois leem FAILED, mas o UPDATE do segundo leva {@code where version = ?} com a
     * versão antiga, não altera nenhuma linha e falha (travamento otimista, ADR 0006): também 409.
     */
    public Tenant reprocess(UUID id) {
        Tenant restarted;
        try {
            restarted = transaction.execute(status -> {
                Tenant tenant = repository.findById(id).orElseThrow(TenantNotFoundException::new);
                tenant.restartProvisioning();
                return tenant;
            });
        } catch (OptimisticLockingFailureException e) {
            throw TenantStatusConflictException.concurrentChange(e);
        }
        auditTransition(restarted, TenantStatus.FAILED, null);
        return provisionAndRecord(restarted);
    }

    /**
     * Na inicialização (T2.6, decisão 1c): uma Empresa em PROVISIONING há mais que
     * {@code stale-after} foi interrompida (a API caiu entre a tx1 e a tx2) e vira FAILED, com o
     * motivo no histórico. Daí em diante, o reprocessamento normal resolve. Usa só transições que o
     * ADR 0006 já tem.
     *
     * <p>Cada Empresa é marcada na sua própria transação, e só se a {@code version} ainda for a lida:
     * se outra instância mexeu nela nesse meio-tempo, ela não é mais "nossa" e fica como está.
     *
     * @return quantas Empresas foram marcadas como FAILED
     */
    public int failInterruptedProvisioning() {
        Duration staleAfter = provisioning.staleAfter();
        Instant cutoff = Instant.now().minus(staleAfter);
        String reason = "Provisionamento interrompido: sem resultado após " + staleAfter.toMinutes()
                + " minutos (a API foi reiniciada no meio?)";

        int failed = 0;
        for (Tenant candidate : repository.findByStatusAndUpdatedAtBefore(TenantStatus.PROVISIONING, cutoff)) {
            UUID id = candidate.getId();
            Long readVersion = candidate.getVersion();
            try {
                Tenant tenant = transaction.execute(status -> {
                    Tenant current = repository.findById(id).orElseThrow();
                    if (!Objects.equals(current.getVersion(), readVersion)) {
                        return null; // alterada depois da consulta: outra operação cuida dela
                    }
                    current.fail(reason);
                    return current;
                });
                if (tenant != null) {
                    auditTransition(tenant, TenantStatus.PROVISIONING, reason);
                    failed++;
                }
            } catch (OptimisticLockingFailureException e) {
                log.info("Empresa {} alterada durante a recuperação; mantida como está", candidate.getSlug());
            }
        }
        return failed;
    }

    /**
     * Etapas 2 e 3, comuns ao cadastro e ao reprocessamento. Recebe a Empresa como a tx1 a deixou
     * (PROVISIONING) e devolve como terminou: ACTIVE ou FAILED.
     *
     * <p><b>Conferência da version na tx2.</b> O provisionamento leva segundos, sem transação. Se
     * nesse meio-tempo outra operação mexeu na Empresa (a recuperação a marcou FAILED; outro
     * reprocessamento começou e definiu OUTRA senha no login), gravar este resultado guardaria uma
     * senha que o banco já não aceita. Então a tx2 só grava se a version ainda for a da tx1; senão,
     * descarta o resultado e responde 409. O {@code where version = ?} do UPDATE cobre a janela
     * entre esta leitura e o commit.
     */
    private Tenant provisionAndRecord(Tenant attempt) {
        UUID id = attempt.getId();
        String slug = attempt.getSlug();
        Long attemptVersion = attempt.getVersion(); // o Hibernate atualiza o campo no flush da tx1

        // Etapa 2: sem transação. A senha só vive em memória até ser criptografada.
        String password = passwordGenerator.generate();
        RuntimeException failure = null;
        try {
            provisioner.provision(slug, password);
        } catch (RuntimeException e) {
            failure = e;
            // Stack trace completo só no log (interno); no histórico, um resumo controlado.
            log.error("Falha ao provisionar a Empresa {} ({})", slug, id, e);
        }

        // Etapa 3: tx2. Relê a Empresa (a da tx1 está "desanexada") e grava o resultado.
        String reason = failure == null ? null : summarize(failure);
        byte[] encryptedPassword = failure == null ? cipher.encrypt(password, slug) : null;
        Tenant finished;
        try {
            finished = transaction.execute(status -> {
                Tenant tenant = repository.findById(id).orElseThrow();
                if (!Objects.equals(tenant.getVersion(), attemptVersion)) {
                    throw TenantStatusConflictException.concurrentChange(null);
                }
                if (encryptedPassword != null) {
                    tenant.activate(encryptedPassword);
                } else {
                    tenant.fail(reason);
                }
                return tenant; // gerenciada: o commit faz o UPDATE (com version) e o INSERT do histórico
            });
        } catch (OptimisticLockingFailureException | TenantStatusConflictException e) {
            log.warn("Resultado do provisionamento da Empresa {} descartado: ela foi alterada por outra"
                    + " operação durante o provisionamento", slug);
            throw e instanceof TenantStatusConflictException conflict
                    ? conflict
                    : TenantStatusConflictException.concurrentChange(e);
        }
        auditTransition(finished, TenantStatus.PROVISIONING, reason);
        return finished;
    }

    /** tx1, com o 409 em duas camadas: a checagem prévia e a constraint (a corrida). */
    private Tenant register(CreateTenantRequest request) {
        // Camada 1: o caso comum, com mensagem clara e sem nem abrir a transação de escrita.
        if (repository.existsBySlug(request.slug())) {
            throw alreadyExists(DUPLICATE_CONSTRAINTS.get("uk_tenant_slug"), null);
        }
        if (repository.existsByCnpj(request.cnpj())) {
            throw alreadyExists(DUPLICATE_CONSTRAINTS.get("uk_tenant_cnpj"), null);
        }

        TenantDatabaseNames names = TenantDatabaseNames.fromSlug(request.slug());
        Tenant tenant = new Tenant(request.slug(), request.name(), request.cnpj(),
                provisioning.host(), provisioning.port(), names.databaseName(), names.username());
        try {
            // saveAndFlush: o INSERT sai AGORA, dentro deste try. Com save, ele sairia só no
            // commit, já fora daqui, e a violação escaparia da tradução abaixo.
            return transaction.execute(status -> repository.saveAndFlush(tenant));
        } catch (DataIntegrityViolationException e) {
            // Camada 2: duas requisições passaram juntas pela camada 1; o banco barrou a segunda.
            String message = DUPLICATE_CONSTRAINTS.get(violatedConstraint(e));
            if (message == null) {
                throw e; // outra constraint: é bug, não duplicidade. Vira 500 no handler.
            }
            throw alreadyExists(message, e);
        }
    }

    private static String violatedConstraint(DataIntegrityViolationException e) {
        // O Hibernate extrai o nome da constraint da mensagem do PostgreSQL (SQLState 23505).
        Throwable cause = e;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation) {
                return violation.getConstraintName();
            }
            cause = cause.getCause();
        }
        return null;
    }

    private static ApiException alreadyExists(String detail, Throwable cause) {
        return cause == null
                ? new ApiException(HttpStatus.CONFLICT, "TENANT_ALREADY_EXISTS", detail)
                : new ApiException(HttpStatus.CONFLICT, "TENANT_ALREADY_EXISTS", detail, cause);
    }

    /**
     * Motivo para o histórico: a NOSSA mensagem (nunca senha) e o tipo da causa raiz. A mensagem
     * da causa raiz fica de fora: vem de bibliotecas e pode trazer SQL ou detalhes internos.
     */
    private static String summarize(RuntimeException failure) {
        // Mensagem só das NOSSAS exceções, que garantidamente não têm senha nem SQL.
        String own = failure instanceof TenantProvisioningException
                ? failure.getMessage()
                : failure.getClass().getSimpleName();
        Throwable root = NestedExceptionUtils.getMostSpecificCause(failure);
        String reason = root == failure ? own : own + " (" + root.getClass().getSimpleName() + ")";
        return reason.length() <= MAX_REASON_LENGTH ? reason : reason.substring(0, MAX_REASON_LENGTH);
    }

    private static void auditTransition(Tenant tenant, TenantStatus from, String reason) {
        var event = tenant.getStatus() == TenantStatus.FAILED ? audit.atWarn() : audit.atInfo();
        event.addKeyValue("tenantId", tenant.getId())
                .addKeyValue("slug", tenant.getSlug())
                .addKeyValue("from", from)
                .addKeyValue("to", tenant.getStatus())
                .addKeyValue("reason", reason)
                // A mensagem repete o essencial: no formato texto (dev), os campos não aparecem.
                .log("Empresa {}: {} -> {}", tenant.getSlug(), from == null ? "(nova)" : from, tenant.getStatus());
    }
}
