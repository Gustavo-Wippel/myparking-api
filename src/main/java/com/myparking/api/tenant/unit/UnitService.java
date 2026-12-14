package com.myparking.api.tenant.unit;

import com.myparking.api.shared.error.ConflictException;
import com.myparking.api.shared.persistence.ConstraintViolations;
import com.myparking.api.tenancy.TenantTransactional;
import com.myparking.api.tenant.unit.dto.UnitRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;

/**
 * Cadastro, consulta e edição de Unidades (RF-01 a RF-03; plano 002, T2.1 e T2.2). Tudo no banco da Empresa da
 * requisição: as transações são {@link TenantTransactional}, nunca o {@code @Transactional} sem
 * nome (que abriria a transação no autenticador).
 */
@Service
public class UnitService {

    private static final Logger log = LoggerFactory.getLogger(UnitService.class);

    static final String CODE_ALREADY_EXISTS = "UNIT_ALREADY_EXISTS";
    private static final String UNIQUE_NAME_INDEX = "ux_unit_name";

    private final UnitRepository repository;
    private final Clock clock;
    private final UnitScope scope;

    public UnitService(UnitRepository repository, Clock clock, UnitScope scope) {
        this.scope = scope;
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * O nome único em duas camadas (RN-16, ADR 0010), como o slug da Empresa no plano 001:
     * <ol>
     *   <li>a consulta: o caso comum, com mensagem clara e sem tentar o INSERT;</li>
     *   <li>o índice {@code ux_unit_name}: duas requisições passaram juntas pela consulta, e o banco
     *       barrou a segunda. A violação vira o MESMO {@code 409}.</li>
     * </ol>
     */
    @TenantTransactional
    public Unit create(UnitRequest request) {
        String name = Unit.normalizeName(request.name());
        if (repository.existsByNameIgnoringCase(name)) {
            throw alreadyExists(name, null);
        }
        Unit unit = save(new Unit(name, request.address(), request.city(), request.state(), clock.instant()));
        log.atInfo().addKeyValue("unitId", unit.getId()).log("Unidade {} criada", unit.getId());
        return unit;
    }

    /**
     * Edição (RF-03, T2.2): substitui nome e endereço, com a mesma regra de nome único, ignorando a
     * própria Unidade. Renomear "Centro" para "CENTRO" passa nas duas camadas: a consulta exclui o
     * próprio id, e no índice a linha é a mesma, com o mesmo {@code lower(name)}.
     *
     * <p>Duas edições simultâneas: a última vence (D34, risco aceito: editar Unidade é raro).
     */
    @TenantTransactional
    public Unit update(long id, UnitRequest request) {
        Unit unit = repository.findById(id).orElseThrow(UnitNotFoundException::new);
        String name = Unit.normalizeName(request.name());
        if (repository.existsByNameIgnoringCaseInAnotherUnit(name, id)) {
            throw alreadyExists(name, null);
        }
        unit.update(name, request.address(), request.city(), request.state(), clock.instant());
        save(unit);
        log.atInfo().addKeyValue("unitId", id).log("Unidade {} editada", id);
        return unit;
    }

    /**
     * {@code saveAndFlush}: o INSERT (ou o UPDATE) sai AGORA, dentro deste try. Com {@code save}, ele
     * poderia sair só no commit, já fora do método, e a violação escaparia da tradução abaixo.
     */
    private Unit save(Unit unit) {
        try {
            return repository.saveAndFlush(unit);
        } catch (DataIntegrityViolationException e) {
            if (!UNIQUE_NAME_INDEX.equals(ConstraintViolations.nameOf(e))) {
                throw e; // outra restrição: é bug, não duplicidade. Vira 500 no handler.
            }
            throw alreadyExists(unit.getName(), e);
        }
    }

    /**
     * As Unidades ao alcance de quem pede, por nome: todas, ou só as do Operador (RN-15). Sem nenhuma
     * atribuída, a lista vem vazia, sem consultar a tabela unit.
     */
    @TenantTransactional(readOnly = true)
    public List<Unit> list() {
        return scope.restriction()
                .map(ids -> ids.isEmpty() ? List.<Unit>of() : repository.findAllByIdInOrderByNameAsc(ids))
                .orElseGet(repository::findAllByOrderByNameAsc);
    }

    /** A Unidade; {@code 404} se não existe OU se está fora do alcance do Operador (RN-15), com o mesmo corpo. */
    @TenantTransactional(readOnly = true)
    public Unit get(long id) {
        scope.require(id);
        return repository.findById(id).orElseThrow(UnitNotFoundException::new);
    }

    private static ConflictException alreadyExists(String name, Throwable cause) {
        return new ConflictException(CODE_ALREADY_EXISTS,
                "Já existe uma Unidade chamada \"" + name + "\" nesta Empresa.", cause);
    }
}
