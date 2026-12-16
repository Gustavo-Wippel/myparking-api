package com.myparking.api.platform;

import com.myparking.api.platform.auth.UserRegistrationService;
import com.myparking.api.platform.dto.CreateTenantRequest;
import com.myparking.api.platform.dto.ReactivateTenantRequest;
import com.myparking.api.platform.dto.RegisterManagerRequest;
import com.myparking.api.platform.dto.RegisteredUserResponse;
import com.myparking.api.platform.dto.SuspendTenantRequest;
import com.myparking.api.platform.dto.TenantDetailResponse;
import com.myparking.api.platform.dto.TenantResponse;
import com.myparking.api.tenant.user.TenantRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import com.myparking.api.shared.security.Permissions;
import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;

/**
 * Endpoints da plataforma para as Empresas. Exigem uma Sessão de Admin da plataforma
 * ({@code SecurityConfig}, T2.3 do plano 003; antes, a chave {@code X-Platform-Key}). As mudanças de
 * status gravam o Admin que as pediu (RF-13 da análise 003): o id vem do {@code sub} do JWT, já
 * conferido pelo Spring Security.
 */
@RestController
@PreAuthorize(Permissions.PLATFORM_ADMIN) // além da regra por URL do SecurityConfig: defesa em profundidade
@RequestMapping("/platform/tenants")
public class PlatformTenantController {

    private final TenantProvisioningService provisioningService;
    private final TenantQueryService queryService;
    private final TenantLifecycleService lifecycleService;
    private final UserRegistrationService registrations;

    public PlatformTenantController(TenantProvisioningService provisioningService,
                                    TenantQueryService queryService,
                                    TenantLifecycleService lifecycleService,
                                    UserRegistrationService registrations) {
        this.registrations = registrations;
        this.provisioningService = provisioningService;
        this.queryService = queryService;
        this.lifecycleService = lifecycleService;
    }

    /**
     * 201 Created nos dois desfechos (decisão 3a): o cadastro existe, e o corpo diz se a Empresa
     * ficou ACTIVE ou FAILED. O header Location aponta para o recurso criado.
     */
    @PostMapping
    public ResponseEntity<TenantResponse> create(@Valid @RequestBody CreateTenantRequest request,
                                                 @AuthenticationPrincipal Jwt admin) {
        Tenant tenant = provisioningService.create(request, idOf(admin));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(tenant.getId()).toUri();
        return ResponseEntity.created(location).body(TenantResponse.from(tenant));
    }

    /**
     * Lista paginada: {@code ?page=0&size=20&sort=name,asc&status=FAILED&q=demo}. O Spring monta o
     * {@link Pageable} a partir de page, size e sort; sem eles, valem os padrões abaixo. Um
     * {@code size} acima de {@code spring.data.web.pageable.max-page-size} é reduzido ao teto.
     *
     * <p>{@link PagedModel} em vez de {@code Page}: o {@code Page} serializado direto expõe a
     * estrutura interna do Spring (pageable, sort, first, last...), que pode mudar entre versões.
     * O PagedModel é o formato estável: {@code content} e {@code page}.
     *
     * <p>{@code q}, a busca (plano 004, T1.4): no nome, no slug e, com um número, no CNPJ
     * ({@link TenantSpecifications#matches}). O {@code @Size} num {@code @RequestParam} liga a validação de método
     * embutida no Spring MVC (6.1+): um {@code q} longo demais vira {@code 400} antes de chegar ao banco. Só o Admin
     * chega aqui: a regra por URL do {@code SecurityConfig} recusa os outros antes, com {@code 403}.
     */
    @GetMapping
    public PagedModel<TenantResponse> list(
            @RequestParam(required = false) TenantStatus status,
            @RequestParam(required = false)
            @Size(max = TenantSpecifications.MAX_QUERY_LENGTH,
                    message = "Busca deve ter no máximo " + TenantSpecifications.MAX_QUERY_LENGTH + " caracteres")
            String q,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return new PagedModel<>(queryService.list(status, q, pageable).map(TenantResponse::from));
    }

    /**
     * Reprocessa uma Empresa FAILED, ou PROVISIONING parada há mais que stale-after (T2.6). 200 com
     * a Empresa como terminou, ACTIVE ou FAILED (o mesmo critério do cadastro). Outro status,
     * PROVISIONING recente ou outra operação simultânea: 409 TENANT_STATUS_CONFLICT; id
     * inexistente: 404.
     */
    @PostMapping("/{id}/reprocess")
    public TenantResponse reprocess(@PathVariable UUID id, @AuthenticationPrincipal Jwt admin) {
        return TenantResponse.from(provisioningService.reprocess(id, idOf(admin)));
    }

    /** Detalhe com o histórico de status; 404 TENANT_NOT_FOUND se o id não existir. */
    /** Suspende (T4.1): a partir da próxima requisição, a Empresa recebe 403 TENANT_SUSPENDED. */
    @PostMapping("/{id}/suspend")
    public TenantResponse suspend(@PathVariable UUID id, @Valid @RequestBody SuspendTenantRequest request,
                                  @AuthenticationPrincipal Jwt admin) {
        return TenantResponse.from(lifecycleService.suspend(id, request.reason(), idOf(admin)));
    }

    /** Reativa (T4.1): volta a ser atendida, com os mesmos dados. O corpo é opcional. */
    @PostMapping("/{id}/reactivate")
    public TenantResponse reactivate(@PathVariable UUID id,
                                     @Valid @RequestBody(required = false) ReactivateTenantRequest request,
                                     @AuthenticationPrincipal Jwt admin) {
        return TenantResponse.from(lifecycleService.reactivate(id, request == null ? null : request.reason(),
                idOf(admin)));
    }

    @GetMapping("/{id}")
    public TenantDetailResponse get(@PathVariable UUID id) {
        return TenantDetailResponse.from(queryService.get(id));
    }

    /**
     * O primeiro Gestor da Empresa (RF-07), que recebe um Convite por e-mail. A Empresa precisa estar
     * ACTIVE: o cadastro dele vai para o banco dela. Um e-mail já usado na plataforma responde {@code 500},
     * sem dizer por quê (RN-11, ADR 0015).
     */
    @PostMapping("/{id}/managers")
    @ResponseStatus(HttpStatus.CREATED)
    public RegisteredUserResponse registerManager(@PathVariable UUID id,
                                                  @Valid @RequestBody RegisterManagerRequest request,
                                                  @AuthenticationPrincipal Jwt admin) {
        Tenant tenant = queryService.get(id);
        if (tenant.getStatus() != TenantStatus.ACTIVE) {
            throw new TenantStatusConflictException("A Empresa precisa estar ativa para receber um Gestor.");
        }
        UserRegistrationService.Registration manager = registrations.register(
                new UserRegistrationService.TenantRef(tenant.getId(), tenant.getSlug(), tenant.getName()),
                request.name(), request.email(), TenantRole.MANAGER, idOf(admin));
        return RegisteredUserResponse.of(manager.user(), manager.invited());
    }

    /** O id do Admin da Sessão: o {@code sub} do JWT. */
    private static UUID idOf(Jwt admin) {
        return UUID.fromString(admin.getSubject());
    }
}
