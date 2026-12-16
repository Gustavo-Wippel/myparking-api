package com.myparking.api.tenant.unit;

import com.myparking.api.tenant.unit.dto.UnitOccupancyResponse;
import com.myparking.api.tenant.unit.dto.UnitRequest;
import com.myparking.api.tenant.unit.dto.UnitResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import com.myparking.api.shared.security.Permissions;
import org.springframework.security.access.prepost.PreAuthorize;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

/**
 * As Unidades da Empresa da Sessão (a claim {@code tenant} do JWT). Sem exclusão:
 * uma Unidade tem Estadias no histórico (RN-15), então {@code DELETE} responde {@code 405}.
 */
@RestController
@PreAuthorize(Permissions.MANAGER) // seguro por padrão: as leituras ampliam no método (RN-14)
@RequestMapping("/units")
class UnitController {

    private final UnitService service;

    UnitController(UnitService service) {
        this.service = service;
    }

    /** 201 Created, com o header Location apontando para a Unidade criada. */
    @PostMapping
    ResponseEntity<UnitResponse> create(@Valid @RequestBody UnitRequest request) {
        UnitWithCapacity unit = service.create(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(unit.unit().getId()).toUri();
        return ResponseEntity.created(location).body(UnitResponse.from(unit));
    }

    /** Todas as Unidades, por nome. Sem paginação: uma Empresa tem poucas (análise 002, seção 5). */
    @PreAuthorize(Permissions.TENANT_MEMBER)
    @GetMapping
    List<UnitResponse> list() {
        return service.list().stream().map(UnitResponse::from).toList();
    }

    /**
     * As Vagas livres de cada Unidade ao alcance, por tipo (plano 005, T3.4): o contador da tela inicial.
     * Todos os Perfis da Empresa; o Operador vê só as Unidades dele. O caminho fixo {@code /occupancy}
     * vence o {@code /{id}}: o Spring escolhe o padrão mais específico (sem variável).
     */
    @PreAuthorize(Permissions.TENANT_MEMBER)
    @GetMapping("/occupancy")
    List<UnitOccupancyResponse> occupancy() {
        return service.occupancy();
    }

    @PreAuthorize(Permissions.TENANT_MEMBER)
    @GetMapping("/{id}")
    UnitResponse get(@PathVariable long id) {
        return UnitResponse.from(service.get(id));
    }

    /** Edição (T2.2): substitui nome, endereço, Capacidade e Política (T3.2 do plano 005); 200 com a Unidade como ficou. */
    @PutMapping("/{id}")
    UnitResponse update(@PathVariable long id, @Valid @RequestBody UnitRequest request) {
        return UnitResponse.from(service.update(id, request));
    }
}
