package com.myparking.api.tenant.unit;

import com.myparking.api.tenancy.TenantTransactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * As Unidades atribuídas a cada Operador (RN-15, T5.4), no banco da Empresa. Quem pode atribuir, e a
 * quem, é conferido antes, no {@code TeamService}.
 */
@Service
public class UnitAssignmentService {

    private static final Logger log = LoggerFactory.getLogger(UnitAssignmentService.class);

    private final OperatorUnitRepository assignments;
    private final UnitRepository units;
    private final Clock clock;

    public UnitAssignmentService(OperatorUnitRepository assignments, UnitRepository units, Clock clock) {
        this.assignments = assignments;
        this.units = units;
        this.clock = clock;
    }

    /**
     * Troca o conjunto inteiro (o {@code PUT}): o que vier é o que fica; uma lista vazia tira todas. Uma
     * Unidade inexistente recusa tudo com {@code 404 UNIT_NOT_FOUND}, sem gravar nada.
     *
     * <p>Duas trocas simultâneas para o mesmo Operador podem colidir na chave primária e uma delas
     * responde {@code 500}: risco aceito, como a edição de Unidade (D34); atribuir é raro.
     *
     * @return as Unidades do Operador, em ordem
     */
    @TenantTransactional
    public List<Long> replace(UUID operatorId, Collection<Long> unitIds) {
        Set<Long> wanted = new TreeSet<>(unitIds);
        if (units.countByIdIn(wanted) != wanted.size()) {
            throw new UnitNotFoundException();
        }
        assignments.deleteByUserId(operatorId);
        Instant now = clock.instant();
        assignments.saveAll(wanted.stream().map(unitId -> new OperatorUnit(operatorId, unitId, now)).toList());
        log.info("Unidades do Operador {}: {}", operatorId, wanted);
        return List.copyOf(wanted);
    }

    /** Tira todas: na mudança de Perfil e na revogação (T5.4), para nada antigo voltar a valer. */
    @TenantTransactional
    public void clear(UUID userId) {
        int removed = assignments.deleteByUserId(userId);
        if (removed > 0) {
            log.info("{} Unidade(s) do Usuário {} retirada(s)", removed, userId);
        }
    }

    /** As Unidades de cada Operador, para a lista da equipe (uma consulta só). */
    @TenantTransactional(readOnly = true)
    public Map<UUID, List<Long>> byUser() {
        return assignments.findAllOrdered().stream().collect(Collectors.groupingBy(OperatorUnit::userId,
                Collectors.mapping(OperatorUnit::unitId, Collectors.toList())));
    }
}
