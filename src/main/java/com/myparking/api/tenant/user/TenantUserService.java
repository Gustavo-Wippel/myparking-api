package com.myparking.api.tenant.user;

import com.myparking.api.shared.error.ConcealedConflictException;
import com.myparking.api.shared.id.UuidV7;
import com.myparking.api.tenancy.TenantTransactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** O cadastro dos Usuários no banco da Empresa da requisição (o {@code TenantContext}). */
@Service
public class TenantUserService {

    private static final Logger log = LoggerFactory.getLogger(TenantUserService.class);

    private final TenantUserRepository users;
    private final Clock clock;

    public TenantUserService(TenantUserRepository users, Clock clock) {
        this.users = users;
        this.clock = clock;
    }

    /**
     * O primeiro passo de um cadastro (RN-19): grava o Usuário no banco da Empresa, com um id novo. Se o
     * e-mail já estiver aqui, é a sobra de um cadastro que falhou no meio (o autenticador já foi conferido
     * por quem chama e não o conhece): reaproveita, com o MESMO id (RN-11).
     *
     * @param email já normalizado
     */
    @TenantTransactional
    public TenantUser registerOrReuse(String name, String email, TenantRole role) {
        return users.findByEmail(email)
                .map(leftover -> {
                    leftover.reuse(name, role, clock.instant());
                    log.info("Cadastro {} reaproveitado: sobra de um cadastro que falhou no meio", leftover.getId());
                    return leftover;
                })
                .orElseGet(() -> users.save(new TenantUser(UuidV7.next(), name, email, role, clock.instant())));
    }

    /**
     * O cadastro, nesta Empresa, de um Usuário que já existe no autenticador (o Consultor que ganha mais um
     * Vínculo, RN-11), com o id dele. Uma sobra ativa com o mesmo id (uma concessão que falhou no meio) é
     * reaproveitada. Um cadastro desligado (quem já teve Vínculo aqui) ou o e-mail com outro id são
     * recusados como qualquer e-mail usado: o recadastro é melhoria futura (D15).
     */
    @TenantTransactional
    public TenantUser registerExisting(UUID id, String name, String email, TenantRole role) {
        Optional<TenantUser> leftover = users.findById(id);
        if (leftover.isPresent()) {
            if (!leftover.get().isActive()) {
                throw new ConcealedConflictException("Vínculo recusado: o Usuário " + id + " já foi desligado desta Empresa");
            }
            leftover.get().reuse(name, role, clock.instant());
            log.info("Cadastro {} reaproveitado: sobra de uma concessão que falhou no meio", id);
            return leftover.get();
        }
        users.findByEmail(email).ifPresent(other -> {
            throw new ConcealedConflictException("Vínculo recusado: o e-mail do Usuário " + id
                    + " está no cadastro " + other.getId() + " desta Empresa");
        });
        return users.save(new TenantUser(id, name, email, role, clock.instant()));
    }

    /** Muda o Perfil no lugar (RN-10), o último passo da mudança (RN-19). */
    @TenantTransactional
    public TenantUser changeRole(UUID id, TenantRole role) {
        TenantUser user = users.findById(id).orElseThrow(UserNotFoundException::new);
        user.changeRole(role, clock.instant());
        return user;
    }

    /** Marca o cadastro como desligado, o último passo da revogação (RN-19). Desligar de novo não muda nada. */
    @TenantTransactional
    public void deactivate(UUID id) {
        users.findById(id).ifPresent(user -> user.deactivate(clock.instant()));
    }

    /** Todos os cadastros desta Empresa, ativos e desligados, por nome (a lista do Gestor, T5.1). */
    @TenantTransactional(readOnly = true)
    public List<TenantUser> list() {
        return users.findAllByOrderByNameAscIdAsc();
    }

    /** O cadastro, ativo ou não, de um Usuário nesta Empresa. */
    @TenantTransactional(readOnly = true)
    public Optional<TenantUser> find(UUID id) {
        return users.findById(id);
    }

    /**
     * O login nesta Empresa (T4.1, T6.2): o cadastro ativo, com o último acesso gravado; vazio se não há
     * ou foi desligado.
     */
    @TenantTransactional
    public Optional<TenantUser> enter(UUID id) {
        Optional<TenantUser> active = users.findById(id).filter(TenantUser::isActive);
        active.ifPresent(user -> users.recordLogin(id, clock.instant()));
        return active;
    }

    /** O cadastro ativo do Usuário nesta Empresa; vazio se não há ou foi desligado. */
    @TenantTransactional(readOnly = true)
    public Optional<TenantUser> findActive(UUID id) {
        return users.findById(id).filter(TenantUser::isActive);
    }

    /**
     * O cadastro do Admin nesta Empresa, criado na primeira vez que ele entra (RN-16, D21). Cada entrada grava
     * o último acesso, como a de qualquer pessoa.
     *
     * @param email já normalizado
     */
    @TenantTransactional
    public TenantUser platformAdmin(UUID adminId, String email) {
        TenantUser admin = users.findById(adminId).orElseGet(() -> {
            TenantUser created = users.save(TenantUser.platformAdmin(adminId, email, clock.instant()));
            log.info("Admin {} entrou nesta Empresa pela primeira vez: cadastro criado", adminId);
            return created;
        });
        users.recordLogin(adminId, clock.instant()); // a Empresa vê quando o Admin entrou (ADR 0014)
        return admin;
    }
}
