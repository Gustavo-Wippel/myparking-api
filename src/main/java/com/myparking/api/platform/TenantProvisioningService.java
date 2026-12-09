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
import java.time.temporal.ChronoUnit;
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
        auditTransition(registered, null, TenantStatus.PROVISIONING, null);
        return provisionAndRecord(registered);
    }

    /**
     * Reprocessa uma Empresa (T2.6, RF-06) e devolve como terminou: ACTIVE ou FAILED. Aceita:
     * <ul>
     *   <li>FAILED: tx1 FAILED → PROVISIONING;</li>
     *   <li>PROVISIONING parada há mais que {@code stale-after} (a API caiu entre a tx1 e a tx2 de
     *       uma tentativa anterior): tx1 PROVISIONING → FAILED ("interrompido") → PROVISIONING. Duas
     *       linhas de histórico, só com transições do ADR 0006 (decisão A, revisão da T2.6).</li>
     * </ul>
     * Depois, as mesmas etapas 2 e 3 do cadastro. Os passos do provisionador são idempotentes:
     * reaproveitam o login e o banco que já existirem, e o login recebe uma senha nova.
     *
     * <p>409 TENANT_STATUS_CONFLICT: ACTIVE ou SUSPENDED (a entidade recusa); PROVISIONING recente
     * (pode estar em andamento); ou dois reprocessamentos simultâneos (os dois leem a mesma version,
     * e o {@code where version = ?} do UPDATE do segundo não acha a linha: travamento otimista).
     */
    public Tenant reprocess(UUID id) {
        Duration staleAfter = provisioning.staleAfter();
        Restart restart;
        try {
            restart = transaction.execute(status -> {
                Tenant tenant = repository.findById(id).orElseThrow(TenantNotFoundException::new);
                String interruptedReason = null;
                if (tenant.getStatus() == TenantStatus.PROVISIONING) {
                    interruptedReason = requireInterrupted(tenant, staleAfter);
                    tenant.fail(interruptedReason);
                }
                tenant.restartProvisioning();
                return new Restart(tenant, interruptedReason);
            });
        } catch (OptimisticLockingFailureException e) {
            throw TenantStatusConflictException.concurrentChange(e);
        }
        Tenant restarted = restart.tenant();
        if (restart.interruptedReason() != null) {
            auditTransition(restarted, TenantStatus.PROVISIONING, TenantStatus.FAILED, restart.interruptedReason());
        }
        auditTransition(restarted, TenantStatus.FAILED, TenantStatus.PROVISIONING, null);
        return provisionAndRecord(restarted);
    }

    /** O resultado da tx1 do reprocessamento: a Empresa e, se ela estava parada, o motivo gravado. */
    private record Restart(Tenant tenant, String interruptedReason) {
    }

    /**
     * Uma PROVISIONING só é dada como interrompida depois de {@code stale-after} sem mudança. Antes
     * disso, ela pode estar sendo provisionada agora (nesta ou noutra instância), e reprocessar
     * criaria duas tentativas com senhas diferentes. Os timeouts da conexão do provisionador
     * garantem que nenhuma tentativa dure tanto (ProvisioningProperties).
     */
    private static String requireInterrupted(Tenant tenant, Duration staleAfter) {
        Instant interruptedAfter = tenant.getUpdatedAt().plus(staleAfter);
        if (Instant.now().isBefore(interruptedAfter)) {
            throw new TenantStatusConflictException("O provisionamento desta Empresa começou há menos de "
                    + staleAfter.toMinutes() + " minutos e pode estar em andamento. Tente de novo a partir de "
                    + interruptedAfter.truncatedTo(ChronoUnit.SECONDS) + ".");
        }
        return "Provisionamento interrompido: sem resultado após " + staleAfter.toMinutes()
                + " minutos (a API foi reiniciada no meio?)";
    }

    /**
     * Etapas 2 e 3, comuns ao cadastro e ao reprocessamento. Recebe a Empresa como a tx1 a deixou
     * (PROVISIONING) e devolve como terminou: ACTIVE ou FAILED.
     *
     * <p><b>Conferência da version na tx2.</b> O provisionamento leva segundos, sem transação. Se
     * nesse meio-tempo outra operação mexeu na Empresa (o admin a deu como interrompida; outro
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
        auditTransition(finished, TenantStatus.PROVISIONING, finished.getStatus(), reason);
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

    /**
     * Uma linha de auditoria por transição. O {@code to} é explícito (e não lido da Empresa): no
     * reprocessamento de uma PROVISIONING parada, há duas transições na mesma transação.
     */
    private static void auditTransition(Tenant tenant, TenantStatus from, TenantStatus to, String reason) {
        var event = to == TenantStatus.FAILED ? audit.atWarn() : audit.atInfo();
        event.addKeyValue("tenantId", tenant.getId())
                .addKeyValue("slug", tenant.getSlug())
                .addKeyValue("from", from)
                .addKeyValue("to", to)
                .addKeyValue("reason", reason)
                // A mensagem repete o essencial: no formato texto (dev), os campos não aparecem.
                .log("Empresa {}: {} -> {}", tenant.getSlug(), from == null ? "(nova)" : from, to);
    }
}
