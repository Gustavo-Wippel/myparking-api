package com.myparking.api.platform;

import com.myparking.api.platform.dto.CreateTenantRequest;
import com.myparking.api.platform.dto.ReactivateTenantRequest;
import com.myparking.api.platform.dto.SuspendTenantRequest;
import com.myparking.api.platform.dto.TenantDetailResponse;
import com.myparking.api.platform.dto.TenantResponse;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;

/**
 * Endpoints da plataforma para as Empresas. Protegidos pela chave da plataforma
 * ({@code PlatformKeyFilter}, T2.5a) e restritos ao autenticador: nenhum deles lê dados
 * operacionais de uma Empresa (RN-05).
 */
@RestController
@RequestMapping("/platform/tenants")
public class PlatformTenantController {

    private final TenantProvisioningService provisioningService;
    private final TenantQueryService queryService;
    private final TenantLifecycleService lifecycleService;

    public PlatformTenantController(TenantProvisioningService provisioningService,
                                    TenantQueryService queryService,
                                    TenantLifecycleService lifecycleService) {
        this.provisioningService = provisioningService;
        this.queryService = queryService;
        this.lifecycleService = lifecycleService;
    }

    /**
     * 201 Created nos dois desfechos (decisão 3a): o cadastro existe, e o corpo diz se a Empresa
     * ficou ACTIVE ou FAILED. O header Location aponta para o recurso criado.
     */
    @PostMapping
    public ResponseEntity<TenantResponse> create(@Valid @RequestBody CreateTenantRequest request) {
        Tenant tenant = provisioningService.create(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(tenant.getId()).toUri();
        return ResponseEntity.created(location).body(TenantResponse.from(tenant));
    }

    /**
     * Lista paginada: {@code ?page=0&size=20&sort=name,asc&status=FAILED}. O Spring monta o
     * {@link Pageable} a partir de page, size e sort; sem eles, valem os padrões abaixo. Um
     * {@code size} acima de {@code spring.data.web.pageable.max-page-size} é reduzido ao teto.
     *
     * <p>{@link PagedModel} em vez de {@code Page}: o {@code Page} serializado direto expõe a
     * estrutura interna do Spring (pageable, sort, first, last...), que pode mudar entre versões.
     * O PagedModel é o formato estável: {@code content} e {@code page}.
     */
    @GetMapping
    public PagedModel<TenantResponse> list(
            @RequestParam(required = false) TenantStatus status,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return new PagedModel<>(queryService.list(status, pageable).map(TenantResponse::from));
    }

    /**
     * Reprocessa uma Empresa FAILED, ou PROVISIONING parada há mais que stale-after (T2.6). 200 com
     * a Empresa como terminou, ACTIVE ou FAILED (o mesmo critério do cadastro). Outro status,
     * PROVISIONING recente ou outra operação simultânea: 409 TENANT_STATUS_CONFLICT; id
     * inexistente: 404.
     */
    @PostMapping("/{id}/reprocess")
    public TenantResponse reprocess(@PathVariable UUID id) {
        return TenantResponse.from(provisioningService.reprocess(id));
    }

    /** Detalhe com o histórico de status; 404 TENANT_NOT_FOUND se o id não existir. */
    /** Suspende (T4.1): a partir da próxima requisição, a Empresa recebe 403 TENANT_SUSPENDED. */
    @PostMapping("/{id}/suspend")
    public TenantResponse suspend(@PathVariable UUID id, @Valid @RequestBody SuspendTenantRequest request) {
        return TenantResponse.from(lifecycleService.suspend(id, request.reason()));
    }

    /** Reativa (T4.1): volta a ser atendida, com os mesmos dados. O corpo é opcional. */
    @PostMapping("/{id}/reactivate")
    public TenantResponse reactivate(@PathVariable UUID id,
                                     @Valid @RequestBody(required = false) ReactivateTenantRequest request) {
        return TenantResponse.from(lifecycleService.reactivate(id, request == null ? null : request.reason()));
    }

    @GetMapping("/{id}")
    public TenantDetailResponse get(@PathVariable UUID id) {
        return TenantDetailResponse.from(queryService.get(id));
    }
}
