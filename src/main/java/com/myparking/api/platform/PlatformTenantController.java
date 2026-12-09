package com.myparking.api.platform;

import com.myparking.api.platform.dto.CreateTenantRequest;
import com.myparking.api.platform.dto.TenantResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;

/**
 * Endpoints da plataforma para as Empresas. Protegidos pela chave da plataforma
 * ({@code PlatformKeyFilter}, T2.5a) e restritos ao autenticador: nenhum deles lê dados
 * operacionais de uma Empresa (RN-05).
 */
@RestController
@RequestMapping("/platform/tenants")
public class PlatformTenantController {

    private final TenantProvisioningService provisioningService;

    public PlatformTenantController(TenantProvisioningService provisioningService) {
        this.provisioningService = provisioningService;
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
}
