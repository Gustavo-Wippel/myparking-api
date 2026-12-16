package com.myparking.api.platform.auth;

import com.myparking.api.platform.TenantOptionView;
import com.myparking.api.platform.TenantRepository;
import com.myparking.api.platform.TenantStatus;
import com.myparking.api.shared.security.ActionNotAllowedException;
import com.myparking.api.shared.security.JwtIssuer;
import com.myparking.api.shared.security.LoginRoles;
import com.myparking.api.shared.security.MinimumResponseTime;
import com.myparking.api.tenancy.TenantAvailability;
import com.myparking.api.tenancy.TenantContext;
import com.myparking.api.tenancy.TenantSuspendedException;
import com.myparking.api.tenancy.TenantUnavailableException;
import com.myparking.api.tenant.user.TenantUser;
import com.myparking.api.tenant.user.TenantUserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * O login (RF-01, RN-03, RN-06, ADR 0011): confere e-mail e senha e abre a Sessão, direto ou depois da
 * escolha da Empresa.
 *
 * <pre>
 * 1º passo, POST /auth/login (e-mail e senha)
 *   ├─ uma opção só (o Gestor, o Operador, o Consultor de uma Empresa)  → a Sessão
 *   └─ várias (o Admin: "Plataforma" e as Empresas; o Consultor de várias) → a lista e um tíquete
 * 2º passo, POST /auth/login/tenant (o tíquete e a escolha)                  → a Sessão
 * </pre>
 *
 * <p><b>Dois bancos.</b> O autenticador diz QUAIS Empresas o Usuário pode abrir (os Vínculos) e se elas
 * estão ACTIVE; o Perfil e o nome moram no banco da Empresa (ADR 0013). O login só lê o banco da Empresa
 * que vai abrir, nunca o das outras da lista.
 *
 * <p><b>Por que o {@code DaoAuthenticationProvider} do Spring</b>, e não um {@code if} com o
 * {@code passwordEncoder.matches}: ele já resolve o ataque de tempo. Quando o e-mail não existe, ele
 * calcula o hash de uma senha falsa mesmo assim ({@code mitigateAgainstTimingAttack}); sem isso, "e-mail
 * inexistente" responderia em 1 ms e "senha errada" em 50 ms (o tempo do Argon2), e o cronômetro
 * revelaria quais e-mails existem. O provider é criado aqui dentro, e não como bean: um
 * {@code UserDetailsService} ou {@code AuthenticationManager} exposto mudaria a configuração automática
 * do Spring Security, e o resto da API autentica pelo JWT, não por senha.
 */
@Service
public class LoginService {

    public static final String PLATFORM_ADMIN = LoginRoles.PLATFORM_ADMIN;

    private static final Logger log = LoggerFactory.getLogger(LoginService.class);

    private final UserRepository users;
    private final SessionRepository sessions;
    private final MembershipRepository memberships;
    private final TenantRepository tenants;
    private final TenantUserService tenantUsers;
    private final TenantAvailability availability;
    private final LoginTickets tickets;
    private final JwtIssuer issuer;
    private final Clock clock;
    private final DaoAuthenticationProvider passwordCheck;
    private final LoginThrottle throttle;
    private final MinimumResponseTime minimumTime;

    public LoginService(UserRepository users, SessionRepository sessions, MembershipRepository memberships,
                        TenantRepository tenants, TenantUserService tenantUsers, TenantAvailability availability,
                        LoginTickets tickets, JwtIssuer issuer, PasswordEncoder passwordEncoder, Clock clock,
                        LoginThrottle throttle, MinimumResponseTime minimumTime) {
        this.users = users;
        this.sessions = sessions;
        this.memberships = memberships;
        this.tenants = tenants;
        this.tenantUsers = tenantUsers;
        this.availability = availability;
        this.tickets = tickets;
        this.throttle = throttle;
        this.minimumTime = minimumTime;
        this.issuer = issuer;
        this.clock = clock;
        this.passwordCheck = new DaoAuthenticationProvider(this::loadUser);
        this.passwordCheck.setPasswordEncoder(passwordEncoder);
    }

    /** O que o primeiro passo devolve: a Sessão aberta, ou a escolha a fazer. */
    public sealed interface LoginOutcome permits LoginResult, TenantChoice {
    }

    /** Uma Sessão aberta e o token que a representa. */
    public record LoginResult(User user, Session session, String role, String tenantSlug, String token,
                              String name, String tenantName)
            implements LoginOutcome {
    }

    /**
     * A escolha (RN-06): o tíquete do segundo passo, quando ele vence, se a "Plataforma" é uma opção (só
     * para o Admin) e as Empresas ACTIVE que o Usuário pode abrir, em ordem de nome.
     */
    public record TenantChoice(String ticket, Instant expiresAt, boolean platform, List<TenantOptionView> tenants)
            implements LoginOutcome {
    }

    /**
     * Toda resposta, de sucesso ou de falha, leva pelo menos o tempo mínimo (RN-05). O bloqueio é conferido
     * ANTES da senha: bloqueado, nem a senha certa entra (RN-04), e a resposta é a de senha errada (RN-03).
     */
    public LoginOutcome login(String email, String password) {
        return minimumTime.apply(() -> doLogin(User.normalizeEmail(email), password));
    }

    /**
     * O segundo passo: troca o tíquete e a escolha pela Sessão, sem pedir a senha de novo.
     *
     * <p>A escolha é conferida de novo aqui, e não copiada do primeiro passo: um Vínculo revogado ou uma
     * Empresa suspensa nesses 2 minutos já valem. Uma Empresa fora das opções do Usuário (exista ela ou
     * não) dá o mesmo {@code 403}.
     *
     * <p>Uma transação só no autenticador: o tíquete só é gasto se a Sessão abrir (ver
     * {@link LoginTickets#redeem}).
     *
     * @param tenantSlug a Empresa escolhida, ou {@code null} para a "Plataforma" (só o Admin)
     */
    @Transactional("authTransactionManager")
    public LoginResult chooseTenant(String ticket, String tenantSlug) {
        UUID userId = tickets.redeem(ticket);
        User user = users.findById(userId).orElseThrow(InvalidLoginTicketException::new);
        if (tenantSlug == null) {
            if (!user.isPlatformAdmin()) {
                log.warn("Escolha recusada: Usuário {} pediu a Plataforma sem ser Admin", user.getId());
                throw new ActionNotAllowedException();
            }
            return openPlatform(user);
        }
        TenantOptionView tenant = tenants.findOptionViewBySlug(tenantSlug)
                .filter(candidate -> user.isPlatformAdmin()
                        || memberships.existsById(new Membership.Key(user.getId(), candidate.id())))
                .orElseThrow(() -> {
                    // O slug não vai para o log: veio do cliente, e pode nem ser um slug.
                    log.warn("Escolha recusada: Usuário {} pediu uma Empresa fora das opções dele", user.getId());
                    return new ActionNotAllowedException();
                });
        return openTenant(user, tenant);
    }

    private LoginOutcome doLogin(String email, String password) {
        if (throttle.isLocked(email)) {
            log.warn("Login recusado: e-mail bloqueado por tentativas");
            throw new InvalidCredentialsException();
        }
        User user = checkPassword(email, password);
        throttle.recordSuccess(email);

        if (user.isPlatformAdmin()) {
            // O Admin escolhe entre a "Plataforma" e as Empresas ACTIVE (RN-16). Sem nenhuma, só há uma
            // opção, e ele entra direto.
            List<TenantOptionView> active = tenants.findOptionViewsByStatusOrderByName(TenantStatus.ACTIVE);
            return active.isEmpty() ? openPlatform(user) : choice(user, true, active);
        }

        List<UUID> tenantIds = memberships.findByIdUserId(user.getId()).stream().map(Membership::tenantId).toList();
        List<TenantOptionView> mine = tenantIds.isEmpty() ? List.of()
                : tenants.findOptionViewsByIdInOrderByName(tenantIds);
        if (mine.isEmpty()) {
            log.warn("Login recusado: Usuário {} sem Vínculo com nenhuma Empresa", user.getId());
            throw new InvalidCredentialsException();
        }
        List<TenantOptionView> active = mine.stream().filter(t -> t.status() == TenantStatus.ACTIVE).toList();
        if (active.size() > 1) {
            return choice(user, false, active);
        }
        if (active.size() == 1) {
            return openTenant(user, active.getFirst());
        }
        // Nenhuma ACTIVE: quem acertou a senha fica sabendo por quê (RN-03), a suspensa primeiro.
        return openTenant(user, mine.stream().filter(t -> t.status() == TenantStatus.SUSPENDED).findFirst()
                .orElse(mine.getFirst()));
    }

    private TenantChoice choice(User user, boolean platform, List<TenantOptionView> active) {
        LoginTickets.Issued issued = tickets.issue(user.getId());
        log.info("Login: Usuário {} conferido; {} opções para escolher", user.getId(),
                active.size() + (platform ? 1 : 0));
        return new TenantChoice(issued.ticket(), issued.expiresAt(), platform, active);
    }

    private LoginResult openPlatform(User user) {
        Session session = sessions.save(Session.platform(user.getId(), clock.instant()));
        String token = issuer.issue(user.getId(), session.getId(), PLATFORM_ADMIN, null,
                session.getCreatedAt(), session.getExpiresAt());
        log.info("Login: Usuário {} abriu a Sessão {} (Plataforma)", user.getId(), session.getId());
        return new LoginResult(user, session, PLATFORM_ADMIN, null, token, TenantUser.PLATFORM_ADMIN_NAME, null);
    }

    /**
     * Abre a Sessão numa Empresa: a situação dela (RN-03, ADR 0005), depois o Perfil, lido no banco dela
     * ({@link TenantContext#callAs}). O Admin ganha ali o cadastro dele na primeira vez (RN-16).
     */
    private LoginResult openTenant(User user, TenantOptionView tenant) {
        switch (tenant.status()) {
            case ACTIVE -> { } // segue abaixo
            case SUSPENDED -> {
                log.warn("Login recusado: Usuário {} na Empresa {}, suspensa", user.getId(), tenant.slug());
                throw new TenantSuspendedException();
            }
            case PROVISIONING, FAILED -> {
                log.warn("Login recusado: Usuário {} na Empresa {}, {}", user.getId(), tenant.slug(), tenant.status());
                throw new TenantUnavailableException();
            }
        }
        if (!availability.isAvailable(tenant.slug())) {
            log.warn("Login recusado: Empresa {} indisponível nesta instância", tenant.slug());
            throw new TenantUnavailableException();
        }

        TenantUser profile = TenantContext.callAs(tenant.slug(), () -> user.isPlatformAdmin()
                ? tenantUsers.platformAdmin(user.getId(), user.getEmail())
                : tenantUsers.enter(user.getId()).orElse(null));
        if (profile == null) {
            // Vínculo no autenticador sem cadastro ativo na Empresa: não deveria acontecer (a RN-19 grava a
            // Empresa primeiro e, ao revogar, apaga o Vínculo primeiro). Na dúvida, não entra.
            log.warn("Login recusado: Usuário {} tem Vínculo com a Empresa {}, mas nenhum cadastro ativo nela",
                    user.getId(), tenant.slug());
            throw new InvalidCredentialsException();
        }

        String role = profile.getRole().name();
        Session session = sessions.save(Session.inTenant(user.getId(), tenant.id(), clock.instant()));
        String token = issuer.issue(user.getId(), session.getId(), role, tenant.slug(),
                session.getCreatedAt(), session.getExpiresAt());
        log.info("Login: Usuário {} abriu a Sessão {} na Empresa {} como {}{}", user.getId(), session.getId(),
                tenant.slug(), role, user.isPlatformAdmin() ? " (Admin da plataforma, ADR 0014)" : "");
        return new LoginResult(user, session, role, tenant.slug(), token, profile.getName(), tenant.name());
    }

    private User checkPassword(String email, String password) {
        try {
            var authentication = passwordCheck.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(email, password));
            return ((Credentials) authentication.getPrincipal()).user();
        } catch (AuthenticationException e) {
            throttle.recordFailure(email);
            // O id quando o e-mail existe (para investigar um ataque a uma conta); nunca o e-mail: numa
            // tentativa com e-mail inexistente, ele seria um dado de terceiro.
            users.findByEmail(email).ifPresentOrElse(
                    user -> log.warn("Login recusado: senha incorreta para o Usuário {}", user.getId()),
                    () -> log.warn("Login recusado: e-mail não cadastrado ou Convite pendente"));
            throw new InvalidCredentialsException();
        }
    }

    /**
     * Para o provider, o "usuário" é o e-mail com o hash. Sem hash (Convite não aceito) é o mesmo que não
     * existir: o provider faz o hash falso, e o tempo da resposta não muda.
     */
    private UserDetails loadUser(String email) {
        return users.findByEmail(email)
                .filter(user -> user.getPasswordHash().isPresent())
                .map(Credentials::new)
                .orElseThrow(() -> new UsernameNotFoundException("not found"));
    }

    /** O {@link UserDetails} que o provider confere, levando junto o nosso {@link User}. */
    private static final class Credentials extends org.springframework.security.core.userdetails.User {

        private final transient User user;

        Credentials(User user) {
            super(user.getId().toString(), user.getPasswordHash().orElseThrow(), List.of());
            this.user = user;
        }

        User user() {
            return user;
        }
    }
}
