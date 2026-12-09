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
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.UUID;

/**
 * Cadastra uma Empresa e provisiona o banco dela, de forma síncrona (análise 001, D13).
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
        String slug = request.slug();

        // Etapa 1: tx1. Grava PROVISIONING e confirma.
        Tenant registered = register(request);
        auditTransition(registered, null, null);

        // Etapa 2: sem transação. A senha só vive em memória até ser criptografada.
        String password = passwordGenerator.generate();
        RuntimeException failure = null;
        try {
            provisioner.provision(slug, password);
        } catch (RuntimeException e) {
            failure = e;
            // Stack trace completo só no log (interno); no histórico, um resumo controlado.
            log.error("Falha ao provisionar a Empresa {} ({})", slug, registered.getId(), e);
        }

        // Etapa 3: tx2. Relê a Empresa (a da tx1 está "desanexada") e grava o resultado.
        String reason = failure == null ? null : summarize(failure);
        byte[] encryptedPassword = failure == null ? cipher.encrypt(password, slug) : null;
        UUID id = registered.getId();
        Tenant finished = transaction.execute(status -> {
            Tenant tenant = repository.findById(id).orElseThrow();
            if (encryptedPassword != null) {
                tenant.activate(encryptedPassword);
            } else {
                tenant.fail(reason);
            }
            return tenant; // gerenciada: o commit faz o UPDATE (com version) e o INSERT do histórico
        });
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
