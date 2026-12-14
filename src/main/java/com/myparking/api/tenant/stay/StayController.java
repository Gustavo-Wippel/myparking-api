package com.myparking.api.tenant.stay;

import com.myparking.api.tenant.stay.dto.CheckInRequest;
import com.myparking.api.tenant.stay.dto.StayResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import com.myparking.api.shared.security.Permissions;
import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

/**
 * Rotas das Estadias (P4): o Check-in e a lista são da Unidade ({@code /units/{id}/stays}); uma
 * Estadia, depois de criada, tem endereço próprio ({@code /stays/{id}}).
 */
@RestController
@PreAuthorize(Permissions.MANAGER) // seguro por padrão: as leituras ampliam no método (RN-14)
class StayController {

    private final StayService service;

    StayController(StayService service) {
        this.service = service;
    }

    /** 201, com o Location em {@code /stays/{id}}, e não embaixo da Unidade. */
    @PreAuthorize(Permissions.WORKS_THE_LOT)
    @PostMapping("/units/{unitId}/stays")
    ResponseEntity<StayResponse> checkIn(@PathVariable long unitId, @Valid @RequestBody CheckInRequest request) {
        Stay stay = service.checkIn(unitId, request);
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/stays/{id}").buildAndExpand(stay.getId()).toUri();
        return ResponseEntity.created(location).body(StayResponse.from(stay));
    }

    @PreAuthorize(Permissions.TENANT_MEMBER)
    @GetMapping("/units/{unitId}/stays")
    List<StayResponse> listOpen(@PathVariable long unitId) {
        return service.listOpen(unitId).stream().map(StayResponse::from).toList();
    }

    @PreAuthorize(Permissions.TENANT_MEMBER)
    @GetMapping("/stays/{id}")
    StayResponse get(@PathVariable long id) {
        return StayResponse.from(service.get(id));
    }

    /**
     * O Checkout: 200 com a Estadia encerrada, a saída e o valor. POST, e não PUT ou PATCH: é uma ação
     * de negócio que calcula o valor, e não a troca de um campo enviado pelo cliente.
     */
    @PreAuthorize(Permissions.WORKS_THE_LOT)
    @PostMapping("/stays/{id}/checkout")
    StayResponse checkOut(@PathVariable long id) {
        return StayResponse.from(service.checkOut(id));
    }
}
