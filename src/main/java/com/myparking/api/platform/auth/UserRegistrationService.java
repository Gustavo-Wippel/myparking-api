package com.myparking.api.platform.auth;

import com.myparking.api.shared.error.ConcealedConflictException;
import com.myparking.api.shared.mail.EmailSender;
import com.myparking.api.shared.security.ActionNotAllowedException;
import com.myparking.api.shared.security.MinimumResponseTime;
import com.myparking.api.tenancy.TenantContext;
import com.myparking.api.tenant.user.InvitationAcceptedException;
import com.myparking.api.tenant.user.TenantRole;
import com.myparking.api.tenant.user.TenantUser;
import com.myparking.api.tenant.user.TenantUserService;
import com.myparking.api.tenant.user.UserNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * O cadastro de um Usuário numa Empresa, com Convite (RF-07, RF-08; RN-02, RN-11, RN-12, RN-19; ADR 0013).
 *
 * <p><b>Dois bancos, nenhuma transação entre eles.</b> O cadastro grava no banco da Empresa (nome e
 * Perfil) e no autenticador (Usuário e Vínculo). Não existe um "commit" que valha para os dois servidores;
 * qualquer passo pode cair depois do anterior. Por isso a ORDEM foi escolhida para que a falha no meio
 * nunca dê acesso a mais ("segura na falha", RN-19):
 * <ol>
 *   <li>confere no autenticador se o e-mail está livre;</li>
 *   <li>grava o cadastro no banco da Empresa (sozinho, ele não dá acesso a nada: o login exige o
 *       Usuário e o Vínculo, que vêm depois);</li>
 *   <li>grava Usuário, Vínculo e o token do Convite no autenticador, numa transação só;</li>
 *   <li>envia o Convite.</li>
 * </ol>
 * Se cair entre 2 e 3, sobra um cadastro na Empresa sem Usuário: a próxima tentativa o encontra pelo
 * e-mail e o reaproveita, com o mesmo id (RN-11). Nada se duplica.
 *
 * <p><b>O Consultor que já existe</b> (RN-11, T5.1) ganha só o Vínculo, sem Convite: a senha continua a
 * dele. A mesma ordem vale (o banco da Empresa primeiro, com o id que ele já tem).
 *
 * <p><b>Qualquer outro e-mail já usado</b>: {@code 500} comum, sem revelar o motivo
 * ({@link ConcealedConflictException}). A resposta inteira leva o tempo mínimo (RN-05).
 */
@Service
public class UserRegistrationService {

    static final String INVITE_PATH = "/definir-senha";

    private static final Logger log = LoggerFactory.getLogger(UserRegistrationService.class);
    private static final Map<TenantRole, String> ROLE_NAMES = Map.of(
            TenantRole.MANAGER, "Gestor", TenantRole.OPERATOR, "Operador", TenantRole.CONSULTANT, "Consultor");

    private final UserRepository users;
    private final MembershipRepository memberships;
    private final PasswordTokens tokens;
    private final TenantUserService tenantUsers;
    private final EmailSender email;
    private final MinimumResponseTime minimumTime;
    private final TransactionTemplate authTransaction;
    private final Clock clock;

    public UserRegistrationService(UserRepository users, MembershipRepository memberships, PasswordTokens tokens,
                                   TenantUserService tenantUsers, EmailSender email,
                                   MinimumResponseTime minimumTime,
                                   @Qualifier("authTransactionManager") PlatformTransactionManager authTransactions,
                                   Clock clock) {
        this.users = users;
        this.memberships = memberships;
        this.tokens = tokens;
        this.tenantUsers = tenantUsers;
        this.email = email;
        this.minimumTime = minimumTime;
        this.authTransaction = new TransactionTemplate(authTransactions);
        this.clock = clock;
    }

    /** Em que Empresa cadastrar: o id (autenticador), o slug (banco dela) e o nome (para o e-mail). */
    public record TenantRef(UUID id, String slug, String name) {
    }

    /** O cadastro feito, e se foi com Convite (o Consultor que já existe ganha o Vínculo sem Convite). */
    public record Registration(TenantUser user, boolean invited) {
    }

    /**
     * Cadastra e convida, ou concede o Vínculo a um Consultor que já existe (RN-11).
     *
     * @param registeredBy quem cadastrou, para o log (o Admin ou o Gestor; {@code null}: o sistema)
     */
    public Registration register(TenantRef tenant, String name, String rawEmail, TenantRole role, UUID registeredBy) {
        return minimumTime.apply(() -> doRegister(tenant, name, User.normalizeEmail(rawEmail), role, registeredBy));
    }

    /**
     * Reenvia o Convite (RN-12): um link novo, e o anterior deixa de valer ({@link PasswordTokens#issue}).
     * Só para quem tem Vínculo com esta Empresa e ainda não definiu a senha.
     *
     * @throws UserNotFoundException     sem cadastro ativo ou sem Vínculo nesta Empresa
     * @throws InvitationAcceptedException a senha já foi definida: não há Convite a reenviar
     */
    public void resendInvite(TenantRef tenant, UUID userId, UUID requestedBy) {
        TenantUser target = TenantContext.callAs(tenant.slug(), () -> tenantUsers.findActive(userId))
                .orElseThrow(UserNotFoundException::new);
        if (target.getRole() == TenantRole.MANAGER && !isPlatformAdmin(requestedBy)) {
            // RN-09: os Gestores são do Admin. O Gestor não mexe em outro Gestor.
            log.warn("Reenvio recusado: o Usuário {} pediu o Convite de um Gestor sem ser Admin", requestedBy);
            throw new ActionNotAllowedException();
        }
        if (!memberships.existsById(new Membership.Key(userId, tenant.id()))) {
            throw new UserNotFoundException();
        }
        User user = users.findById(userId).orElseThrow(UserNotFoundException::new);
        if (user.getPasswordHash().isPresent()) {
            throw new InvitationAcceptedException();
        }
        String token = tokens.issue(userId, PasswordToken.Purpose.INVITE);
        log.info("Convite do Usuário {} reenviado na Empresa {} por {}", userId, tenant.slug(), requestedBy);
        sendInvite(tenant, target, token);
    }

    private boolean isPlatformAdmin(UUID userId) {
        return users.findById(userId).map(User::isPlatformAdmin).orElse(false);
    }

    private Registration doRegister(TenantRef tenant, String name, String email, TenantRole role, UUID registeredBy) {
        // 1. O e-mail está livre no autenticador? Se não, só o Consultor que já existe passa (RN-11).
        Optional<User> existing = users.findByEmail(email);
        if (existing.isPresent()) {
            if (role == TenantRole.CONSULTANT) {
                return grantConsultant(tenant, name, existing.get(), registeredBy);
            }
            throw new ConcealedConflictException("Cadastro recusado na Empresa " + tenant.slug()
                    + ": o e-mail já é do Usuário " + existing.get().getId());
        }

        // 2. O cadastro no banco da Empresa (ou a sobra de uma tentativa que falhou no meio).
        TenantUser registered = TenantContext.callAs(tenant.slug(),
                () -> tenantUsers.registerOrReuse(name, email, role));

        // 3. Usuário, Vínculo e token, juntos no autenticador.
        String token = authTransaction.execute(status -> {
            users.save(User.invited(registered.getId(), email));
            memberships.save(new Membership(registered.getId(), tenant.id(), role == TenantRole.CONSULTANT,
                    clock.instant()));
            return tokens.issue(registered.getId(), PasswordToken.Purpose.INVITE);
        });
        log.info("Usuário {} cadastrado como {} na Empresa {} por {}", registered.getId(), role, tenant.slug(),
                registeredBy == null ? "o sistema" : registeredBy);

        // 4. O Convite.
        sendInvite(tenant, registered, token);
        return new Registration(registered, true);
    }

    /**
     * O Consultor que já existe ganha o Vínculo com esta Empresa, sem Convite (RN-11). A RN-02 é conferida
     * pela marca dos Vínculos no autenticador: todos os que ele tem precisam ser de Consultor, e nenhum com
     * esta Empresa. O Admin, quem não tem Vínculo nenhum (foi desligado) e o Gestor ou Operador de outra
     * Empresa recebem o mesmo {@code 500} de qualquer e-mail usado.
     */
    private Registration grantConsultant(TenantRef tenant, String name, User user, UUID registeredBy) {
        List<Membership> theirs = memberships.findByIdUserId(user.getId());
        boolean allConsultant = !theirs.isEmpty() && theirs.stream().allMatch(Membership::isConsultant);
        boolean alreadyHere = theirs.stream().anyMatch(membership -> membership.tenantId().equals(tenant.id()));
        if (user.isPlatformAdmin() || !allConsultant || alreadyHere) {
            throw new ConcealedConflictException("Vínculo de Consultor recusado na Empresa " + tenant.slug()
                    + ": o Usuário " + user.getId() + " não é Consultor em todas as Empresas dele, ou já tem "
                    + "Vínculo com esta");
        }

        // A mesma ordem (RN-19): o banco da Empresa primeiro, com o id que o Usuário já tem.
        TenantUser registered = TenantContext.callAs(tenant.slug(),
                () -> tenantUsers.registerExisting(user.getId(), name, user.getEmail(), TenantRole.CONSULTANT));
        authTransaction.executeWithoutResult(status ->
                memberships.save(new Membership(user.getId(), tenant.id(), true, clock.instant())));
        log.info("Usuário {} ganhou Vínculo de Consultor na Empresa {} por {}, sem Convite", user.getId(),
                tenant.slug(), registeredBy);
        return new Registration(registered, false);
    }

    private void sendInvite(TenantRef tenant, TenantUser user, String token) {
        String text = """
                Olá, %s.

                Você foi convidado para acessar a %s no MyParking como %s.

                Para definir a sua senha, abra o link abaixo em até 24 horas:
                %s

                Se você não esperava este convite, ignore este e-mail.
                """.formatted(user.getName(), tenant.name(), ROLE_NAMES.get(user.getRole()),
                email.link(INVITE_PATH, token));
        try {
            email.send(user.getEmail(), "Convite para o MyParking", text);
        } catch (MailException e) {
            throw new InviteNotSentException(e);
        }
        log.info("Convite enviado ao Usuário {}", user.getId());
    }
}
