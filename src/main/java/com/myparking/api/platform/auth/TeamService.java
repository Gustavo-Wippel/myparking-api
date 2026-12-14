package com.myparking.api.platform.auth;

import com.myparking.api.platform.auth.Session.RevokeReason;
import com.myparking.api.platform.auth.UserRegistrationService.TenantRef;
import com.myparking.api.shared.security.ActionNotAllowedException;
import com.myparking.api.tenancy.TenantContext;
import com.myparking.api.tenant.user.RoleChangeConflictException;
import com.myparking.api.tenant.user.TenantRole;
import com.myparking.api.tenant.user.TenantUser;
import com.myparking.api.tenant.user.TenantUserService;
import com.myparking.api.tenant.user.UserNotFoundException;
import com.myparking.api.tenant.unit.UnitAssignmentService;
import com.myparking.api.tenant.unit.UnitsOnlyForOperatorsException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Mudar o Perfil e revogar o Vínculo (RF-09; RN-02, RN-08, RN-09, RN-10, RN-16, RN-19).
 *
 * <p><b>A ordem "segura na falha" (RN-19).</b> Não há transação entre os dois bancos; a ordem garante que
 * uma queda no meio nunca deixe acesso a mais:
 * <ul>
 *   <li><b>Mudar o Perfil:</b> as Sessões do Usuário nesta Empresa são encerradas no autenticador
 *       PRIMEIRO; depois o Perfil muda no banco da Empresa. Se cair no meio, ninguém fica com uma Sessão do
 *       Perfil antigo: o próximo login lê o Perfil que estiver gravado, e repetir o pedido termina a
 *       mudança.</li>
 *   <li><b>A marca de Consultor</b> (V7) segue a mesma ideia: deixar de ser Consultor tira a marca ANTES
 *       (o lado restritivo primeiro); virar Consultor a põe DEPOIS (o lado permissivo por último). Assim uma
 *       queda nunca deixa um Operador marcado como Consultor, o que abriria a RN-02.</li>
 *   <li><b>Revogar:</b> encerra as Sessões e apaga o Vínculo no autenticador, numa transação só; depois
 *       desliga o cadastro na Empresa (nunca o apaga: as Estadias apontam para ele). Se cair no meio, o
 *       Usuário já não entra; repetir o pedido encontra o cadastro ainda ativo, sem Vínculo, e termina.</li>
 * </ul>
 *
 * <p><b>Quem pode (RN-09, RN-16).</b> O Gestor mexe em Operadores e Consultores; só o Admin mexe em
 * Gestores e promove a Gestor. O cadastro do Admin numa Empresa não é revogado nem muda de Perfil, por
 * ninguém. Recusa: {@code 403}.
 */
@Service
public class TeamService {

    private static final Logger log = LoggerFactory.getLogger(TeamService.class);

    private final UserRepository users;
    private final MembershipRepository memberships;
    private final SessionService sessions;
    private final TenantUserService tenantUsers;
    private final UnitAssignmentService unitAssignments;
    private final TransactionTemplate authTransaction;

    public TeamService(UserRepository users, MembershipRepository memberships, SessionService sessions,
                       TenantUserService tenantUsers, UnitAssignmentService unitAssignments,
                       @Qualifier("authTransactionManager") PlatformTransactionManager authTransactions) {
        this.users = users;
        this.memberships = memberships;
        this.sessions = sessions;
        this.tenantUsers = tenantUsers;
        this.unitAssignments = unitAssignments;
        this.authTransaction = new TransactionTemplate(authTransactions);
    }

    /** Muda o Perfil (RN-10). O mesmo Perfil não muda nada, nem encerra Sessões. */
    public TenantUser changeRole(TenantRef tenant, UUID targetId, TenantRole role, UUID actorId) {
        TenantUser target = activeIn(tenant, targetId);
        // Quem pode, ANTES de conferir o Vínculo: o Admin não tem Vínculo nas Empresas (entra pelo privilégio,
        // RN-16), e a tentativa de mudar o cadastro dele tem de dar 403, não 404 (achado na T6.2).
        checkMayManage(actorId, target, role);
        Membership.Key key = new Membership.Key(targetId, tenant.id());
        if (!memberships.existsById(key)) {
            throw new UserNotFoundException(); // sobra de um cadastro que falhou: não tem Vínculo a mudar
        }
        if (target.getRole() == role) {
            return target;
        }
        if (role != TenantRole.CONSULTANT && memberships.findByIdUserId(targetId).size() > 1) {
            throw new RoleChangeConflictException(); // RN-02: só o Consultor tem mais de um Vínculo
        }

        // 1. Autenticador: as Sessões nesta Empresa e, se deixa de ser Consultor, a marca (o lado restritivo).
        boolean leavesConsultant = target.getRole() == TenantRole.CONSULTANT;
        authTransaction.executeWithoutResult(status -> {
            sessions.endAllIn(targetId, tenant.id(), RevokeReason.ROLE_CHANGED);
            if (leavesConsultant) {
                memberships.findById(key).ifPresent(membership -> membership.setConsultant(false));
            }
        });
        // 2. O banco da Empresa: as Unidades saem antes (o lado restritivo), e o Perfil muda.
        TenantUser changed = TenantContext.callAs(tenant.slug(), () -> {
            unitAssignments.clear(targetId);
            return tenantUsers.changeRole(targetId, role);
        });
        // 3. Se vira Consultor, a marca por último (o lado permissivo).
        if (role == TenantRole.CONSULTANT) {
            authTransaction.executeWithoutResult(status ->
                    memberships.findById(key).ifPresent(membership -> membership.setConsultant(true)));
        }
        log.info("Perfil do Usuário {} na Empresa {} mudou de {} para {} por {}", targetId, tenant.slug(),
                target.getRole(), role, actorId);
        return changed;
    }

    /** Revoga o Vínculo (RN-09): a próxima requisição do Usuário nesta Empresa já recebe {@code 401}. */
    public void revoke(TenantRef tenant, UUID targetId, UUID actorId) {
        TenantUser target = activeIn(tenant, targetId);
        checkMayManage(actorId, target, null);

        // 1. Autenticador: Sessões e Vínculo, juntos. Sem Vínculo (uma revogação que caiu no meio), só termina.
        authTransaction.executeWithoutResult(status -> {
            sessions.endAllIn(targetId, tenant.id(), RevokeReason.MEMBERSHIP_REVOKED);
            memberships.findById(new Membership.Key(targetId, tenant.id())).ifPresent(memberships::delete);
        });
        // 2. O banco da Empresa: desligado, nunca apagado.
        TenantContext.callAs(tenant.slug(), () -> {
            unitAssignments.clear(targetId);
            tenantUsers.deactivate(targetId);
            return null;
        });
        log.info("Vínculo do Usuário {} com a Empresa {} revogado por {}", targetId, tenant.slug(), actorId);
    }

    /**
     * Troca as Unidades do Operador (RN-15). Gestor e Consultor alcançam todas: {@code 409}. Não encerra
     * Sessões: o alcance é lido a cada requisição, e a próxima do Operador já vê a mudança.
     */
    public List<Long> assignUnits(TenantRef tenant, UUID targetId, List<Long> unitIds, UUID actorId) {
        TenantUser target = activeIn(tenant, targetId);
        if (target.getRole() != TenantRole.OPERATOR) {
            throw new UnitsOnlyForOperatorsException();
        }
        List<Long> assigned = TenantContext.callAs(tenant.slug(), () -> unitAssignments.replace(targetId, unitIds));
        log.info("Unidades do Operador {} na Empresa {} trocadas por {}", targetId, tenant.slug(), actorId);
        return assigned;
    }

    private TenantUser activeIn(TenantRef tenant, UUID userId) {
        Optional<TenantUser> found = TenantContext.callAs(tenant.slug(), () -> tenantUsers.findActive(userId));
        return found.orElseThrow(UserNotFoundException::new);
    }

    /**
     * RN-09 e RN-16: o cadastro do Admin, ninguém mexe; Gestores (mexer ou promover), só o Admin.
     *
     * @param newRole o Perfil pedido; {@code null} na revogação
     */
    private void checkMayManage(UUID actorId, TenantUser target, TenantRole newRole) {
        if (target.isPlatformAdmin()) {
            log.warn("Recusado: o Usuário {} tentou mudar o cadastro do Admin da plataforma", actorId);
            throw new ActionNotAllowedException();
        }
        boolean touchesManager = target.getRole() == TenantRole.MANAGER || newRole == TenantRole.MANAGER;
        boolean actorIsAdmin = users.findById(actorId).map(User::isPlatformAdmin).orElse(false);
        if (touchesManager && !actorIsAdmin) {
            log.warn("Recusado: o Usuário {} tentou mexer num Gestor sem ser Admin", actorId);
            throw new ActionNotAllowedException();
        }
    }
}
