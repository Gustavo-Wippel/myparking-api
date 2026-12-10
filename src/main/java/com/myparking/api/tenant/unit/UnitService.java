package com.myparking.api.tenant.unit;

import com.myparking.api.shared.error.ConflictException;
import com.myparking.api.shared.persistence.ConstraintViolations;
import com.myparking.api.tenancy.TenantTransactional;
import com.myparking.api.tenant.unit.dto.CreateUnitRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;

/**
 * Cadastro e consulta de Unidades (RF-01, RF-02; plano 002, T2.1). Tudo no banco da Empresa da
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

    public UnitService(UnitRepository repository, Clock clock) {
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
    public Unit create(CreateUnitRequest request) {
        String name = Unit.normalizeName(request.name());
        if (repository.existsByNameIgnoringCase(name)) {
            throw alreadyExists(name, null);
        }
        Unit unit = new Unit(name, request.address(), request.city(), request.state(), clock.instant());
        try {
            // saveAndFlush: o INSERT sai AGORA, dentro deste try. Com save, ele sairia só no commit,
            // já fora do método, e a violação escaparia da tradução abaixo.
            unit = repository.saveAndFlush(unit);
        } catch (DataIntegrityViolationException e) {
            if (!UNIQUE_NAME_INDEX.equals(ConstraintViolations.nameOf(e))) {
                throw e; // outra restrição: é bug, não duplicidade. Vira 500 no handler.
            }
            throw alreadyExists(name, e);
        }
        log.atInfo().addKeyValue("unitId", unit.getId()).log("Unidade {} criada", unit.getId());
        return unit;
    }

    @TenantTransactional(readOnly = true)
    public List<Unit> list() {
        return repository.findAllByOrderByNameAsc();
    }

    @TenantTransactional(readOnly = true)
    public Unit get(long id) {
        return repository.findById(id).orElseThrow(UnitNotFoundException::new);
    }

    private static ConflictException alreadyExists(String name, Throwable cause) {
        return new ConflictException(CODE_ALREADY_EXISTS,
                "Já existe uma Unidade chamada \"" + name + "\" nesta Empresa.", cause);
    }
}
