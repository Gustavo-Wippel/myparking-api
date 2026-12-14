package com.myparking.api.tenant.unit;

import com.myparking.api.shared.security.CurrentSession;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.Set;

/**
 * Até onde a requisição alcança nas Unidades (RN-15, T5.4): o Operador, só as atribuídas a ele; os outros
 * Perfis, todas. É a autorização por DADO (object-level), que o {@code @PreAuthorize} não faz: ele sabe o
 * Perfil, mas não de quem é a Unidade 42. O OWASP chama a falha disso de BOLA (Broken Object Level
 * Authorization), o primeiro risco da lista de APIs.
 *
 * <p>Lido no banco da Empresa a cada requisição, e não guardado no JWT: o Gestor muda as Unidades e a
 * próxima requisição do Operador já vê a mudança, sem novo login (como a Sessão no banco, D4).
 *
 * <p>Quem chama deve estar numa transação da Empresa ({@code @TenantTransactional}): a consulta usa a
 * mesma.
 */
@Component
public class UnitScope {

    private final OperatorUnitRepository assignments;

    public UnitScope(OperatorUnitRepository assignments) {
        this.assignments = assignments;
    }

    /** As Unidades que o Operador alcança; vazio quando não há restrição (Gestor, Consultor, Admin). */
    public Optional<Set<Long>> restriction() {
        return CurrentSession.operatorId().map(assignments::findUnitIdsByUserId);
    }

    /** Se a Unidade está ao alcance da requisição. */
    public boolean reaches(long unitId) {
        return restriction().map(units -> units.contains(unitId)).orElse(true);
    }

    /**
     * A Unidade fora do alcance responde EXATAMENTE como uma inexistente ({@code 404 UNIT_NOT_FOUND}): um
     * {@code 403} contaria ao Operador que a Unidade existe (a regra da T5.1 do plano 002).
     */
    public void require(long unitId) {
        if (!reaches(unitId)) {
            throw new UnitNotFoundException();
        }
    }
}
