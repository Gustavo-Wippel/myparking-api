package com.myparking.api.platform.auth;

import com.myparking.api.platform.TenantOptionView;
import com.myparking.api.platform.TenantRepository;
import com.myparking.api.tenancy.TenantAvailability;
import com.myparking.api.tenancy.TenantContext;
import com.myparking.api.tenant.user.TenantUser;
import com.myparking.api.tenant.user.TenantUserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Os nomes que a barra de cima mostra (plano 004, T1.1, RF-07): o da pessoa e o da Empresa da Sessão.
 *
 * <p>Ficam em dois bancos (ADR 0013): o nome da Empresa no autenticador e o da pessoa no cadastro dela
 * no banco da Empresa ({@link TenantUser}). Por isso a leitura do segundo passa por
 * {@link TenantContext#callAs}: o {@code /auth} fica fora do {@code TenantFilter}, e nada ali escolheu a
 * Empresa antes. A Empresa vem do JWT já conferido, nunca do cliente.
 */
@Service
public class SessionNames {

    private static final Logger log = LoggerFactory.getLogger(SessionNames.class);

    private final TenantRepository tenants;
    private final TenantUserService tenantUsers;
    private final TenantAvailability availability;

    public SessionNames(TenantRepository tenants, TenantUserService tenantUsers, TenantAvailability availability) {
        this.tenants = tenants;
        this.tenantUsers = tenantUsers;
        this.availability = availability;
    }

    /** O nome da pessoa e o da Empresa; sem nome nenhum quando não há como lê-lo. */
    public record Names(String name, String tenantName) {
    }

    /**
     * @param tenantSlug a Empresa da Sessão, ou {@code null} na Sessão "Plataforma"
     */
    public Names of(UUID userId, String tenantSlug) {
        if (tenantSlug == null) {
            // O Usuário do autenticador não tem nome (revisão da análise 004, A1).
            return new Names(TenantUser.PLATFORM_ADMIN_NAME, null);
        }
        String tenantName = tenants.findOptionViewBySlug(tenantSlug).map(TenantOptionView::name).orElse(null);
        if (!availability.isAvailable(tenantSlug)) {
            // O banco desta Empresa não está ligado nesta instância: o nome da pessoa fica de fora, e a resposta
            // continua servindo (o front mostra o e-mail). Não é motivo para derrubar o /auth/me.
            log.warn("Nome não lido: a Empresa {} está indisponível nesta instância", tenantSlug);
            return new Names(null, tenantName);
        }
        String name = TenantContext.callAs(tenantSlug, () -> tenantUsers.find(userId))
                .map(TenantUser::getName).orElse(null);
        return new Names(name, tenantName);
    }
}
