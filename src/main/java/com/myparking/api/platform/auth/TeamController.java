package com.myparking.api.platform.auth;

import com.myparking.api.platform.TenantOptionView;
import com.myparking.api.platform.TenantRepository;
import com.myparking.api.platform.auth.UserRegistrationService.Registration;
import com.myparking.api.platform.auth.UserRegistrationService.TenantRef;
import com.myparking.api.platform.auth.dto.ChangeRoleRequest;
import com.myparking.api.platform.auth.dto.NewTeamMemberRequest;
import com.myparking.api.platform.auth.dto.TeamMemberResponse;
import com.myparking.api.platform.auth.dto.UnitAssignmentRequest;
import com.myparking.api.platform.auth.dto.UnitAssignmentResponse;
import com.myparking.api.platform.dto.RegisteredUserResponse;
import com.myparking.api.tenancy.TenantContext;
import com.myparking.api.tenant.unit.UnitAssignmentService;
import com.myparking.api.tenant.user.TenantRole;
import com.myparking.api.tenant.user.TenantUser;
import com.myparking.api.tenant.user.TenantUserService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import com.myparking.api.shared.security.Permissions;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * A equipe da Empresa da Sessão (RF-08, RF-09; RN-09, RN-11, RN-12, RN-16): o Gestor cadastra Operadores,
 * concede Vínculo a Consultores, vê a lista e reenvia Convites.
 *
 * <p>Fica em {@code platform.auth}, e não em {@code tenant.user}, porque junta os dois bancos (o cadastro
 * na Empresa e o Usuário no autenticador), como o {@link UserRegistrationService}. Assim a dependência
 * entre os pacotes vai num sentido só: {@code platform.auth} → {@code tenant.user}.
 *
 * <p><b>{@code @PreAuthorize} na classe</b> (P4): toda rota aqui exige o Perfil de Gestor, com a regra ao
 * lado do código. O Admin numa Empresa entra como Gestor (T4.1). Quem não é Gestor recebe {@code 403}.
 */
@RestController
@RequestMapping("/users")
@PreAuthorize(Permissions.MANAGER)
public class TeamController {

    private final UserRegistrationService registrations;
    private final TeamService team;
    private final TenantUserService tenantUsers;
    private final UnitAssignmentService unitAssignments;
    private final UserRepository users;
    private final TenantRepository tenants;

    public TeamController(UserRegistrationService registrations, TeamService team, TenantUserService tenantUsers,
                          UnitAssignmentService unitAssignments, UserRepository users, TenantRepository tenants) {
        this.unitAssignments = unitAssignments;
        this.registrations = registrations;
        this.team = team;
        this.tenantUsers = tenantUsers;
        this.users = users;
        this.tenants = tenants;
    }

    /** {@code 201}, com o Convite enviado; ou, para o Consultor que já existe, só o Vínculo (RN-11). */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RegisteredUserResponse register(@Valid @RequestBody NewTeamMemberRequest request,
                                           @AuthenticationPrincipal Jwt manager) {
        Registration registration = registrations.register(currentTenant(), request.name(), request.email(),
                TenantRole.valueOf(request.role()), idOf(manager));
        return RegisteredUserResponse.of(registration.user(), registration.invited());
    }

    /**
     * A equipe inteira, por nome, com os desligados e o Admin marcado (RN-16). Se o Convite está pendente
     * vem do autenticador (o Usuário sem senha), numa consulta só para a lista toda.
     */
    @GetMapping
    public List<TeamMemberResponse> list() {
        List<TenantUser> members = tenantUsers.list();
        Map<UUID, List<Long>> units = unitAssignments.byUser();
        Set<UUID> pending = users.findAllById(members.stream().map(TenantUser::getId).toList()).stream()
                .filter(user -> user.getPasswordHash().isEmpty())
                .map(User::getId)
                .collect(Collectors.toSet());
        return members.stream().map(user -> TeamMemberResponse.of(user, pending.contains(user.getId()),
                units.getOrDefault(user.getId(), List.of()))).toList();
    }

    /**
     * Muda o Perfil (RN-10): {@code 200} com o Usuário como ficou. As Sessões dele nesta Empresa são
     * encerradas, e o próximo login já traz o Perfil novo (RN-08).
     */
    @PutMapping("/{id}/role")
    public TeamMemberResponse changeRole(@PathVariable UUID id, @Valid @RequestBody ChangeRoleRequest request,
                                         @AuthenticationPrincipal Jwt manager) {
        TenantUser changed = team.changeRole(currentTenant(), id, TenantRole.valueOf(request.role()), idOf(manager));
        boolean pending = users.findById(id).map(user -> user.getPasswordHash().isEmpty()).orElse(false);
        return TeamMemberResponse.of(changed, pending, List.of()); // a mudança tira as Unidades (T5.4)
    }

    /**
     * Revoga o Vínculo (RN-09): {@code 204}. O cadastro fica, desligado, e as Sessões dele nesta Empresa caem
     * na hora (RN-08).
     */
    @DeleteMapping("/{id}/membership")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID id, @AuthenticationPrincipal Jwt manager) {
        team.revoke(currentTenant(), id, idOf(manager));
    }

    /**
     * Troca as Unidades do Operador (RN-15): {@code 200} com as que ficaram. A próxima requisição dele já
     * alcança só elas, sem novo login.
     */
    @PutMapping("/{id}/units")
    public UnitAssignmentResponse assignUnits(@PathVariable UUID id, @Valid @RequestBody UnitAssignmentRequest request,
                                              @AuthenticationPrincipal Jwt manager) {
        return new UnitAssignmentResponse(team.assignUnits(currentTenant(), id, request.unitIds(), idOf(manager)));
    }

    /** Reenvia o Convite (RN-12): {@code 204}; o link anterior deixa de valer. */
    @PostMapping("/{id}/invitation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resendInvite(@PathVariable UUID id, @AuthenticationPrincipal Jwt manager) {
        registrations.resendInvite(currentTenant(), id, idOf(manager));
    }

    /** A Empresa da Sessão: o slug, que o {@code TenantFilter} pôs no contexto, com o id e o nome. */
    private TenantRef currentTenant() {
        String slug = TenantContext.current().orElseThrow();
        TenantOptionView tenant = tenants.findOptionViewBySlug(slug).orElseThrow();
        return new TenantRef(tenant.id(), tenant.slug(), tenant.name());
    }

    private static UUID idOf(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
