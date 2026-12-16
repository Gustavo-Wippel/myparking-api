package com.myparking.api.vehicle;

import com.myparking.api.shared.security.Permissions;
import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * {@code GET /vehicle-catalog} (RF-10): as marcas e os modelos, com o tipo de cada modelo, para o
 * front montar a escolha no Check-in sem duplicar o arquivo (D26).
 *
 * <p>Exige a Empresa como qualquer rota fora de {@code /platform} (plano 002, P3), embora o catálogo
 * seja o mesmo para todas: o front sempre manda o header, e o filtro não ganha uma exceção nova.
 */
@RestController
@PreAuthorize(Permissions.MANAGER) // seguro por padrão: as leituras ampliam no método (RN-14)
@RequestMapping("/vehicle-catalog")
class VehicleCatalogController {

    private final VehicleCatalog catalog;

    VehicleCatalogController(VehicleCatalog catalog) {
        this.catalog = catalog;
    }

    @PreAuthorize(Permissions.TENANT_MEMBER)
    @GetMapping
    VehicleCatalogResponse list() {
        return new VehicleCatalogResponse(catalog.brands());
    }

    record VehicleCatalogResponse(List<VehicleCatalog.Brand> brands) {
    }
}
