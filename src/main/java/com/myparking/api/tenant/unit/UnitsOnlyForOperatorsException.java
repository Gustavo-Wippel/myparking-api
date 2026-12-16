package com.myparking.api.tenant.unit;

import com.myparking.api.shared.error.ConflictException;

/** {@code 409 UNITS_ONLY_FOR_OPERATORS} (RN-15): Gestor e Consultor alcançam todas as Unidades. */
public class UnitsOnlyForOperatorsException extends ConflictException {

    public UnitsOnlyForOperatorsException() {
        super("UNITS_ONLY_FOR_OPERATORS", "Só o Operador tem Unidades atribuídas; os outros Perfis alcançam todas.");
    }
}
