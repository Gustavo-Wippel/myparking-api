package com.myparking.api.tenant.user;

import com.myparking.api.shared.id.UuidV7;
import com.myparking.api.tenancy.TenantTransactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;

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
}
