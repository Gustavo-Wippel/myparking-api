package com.myparking.api.tenant.pricing;

import com.myparking.api.tenant.pricing.dto.PriceTableRequest;
import com.myparking.api.tenant.pricing.dto.PriceTableResponse;
import jakarta.validation.Valid;
import com.myparking.api.shared.security.Permissions;
import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A Tabela de preços de uma Unidade (P4: {@code /units/{id}/price-table}). É um recurso só por
 * Unidade, "a Tabela vigente": o {@code PUT} a substitui, e o histórico de versões fica no banco.
 */
@RestController
@PreAuthorize(Permissions.MANAGER) // seguro por padrão: as leituras ampliam no método (RN-14)
@RequestMapping("/units/{unitId}/price-table")
class PriceTableController {

    private final PriceTableService service;

    PriceTableController(PriceTableService service) {
        this.service = service;
    }

    /** 200 com a versão nova, que passa a ser a vigente. */
    @PutMapping
    PriceTableResponse replace(@PathVariable long unitId, @Valid @RequestBody PriceTableRequest request) {
        return PriceTableResponse.from(service.replace(unitId, request));
    }

    @PreAuthorize(Permissions.TENANT_MEMBER)
    @GetMapping
    PriceTableResponse current(@PathVariable long unitId) {
        return PriceTableResponse.from(service.current(unitId));
    }
}
