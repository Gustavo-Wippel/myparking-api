package com.myparking.api.platform.auth.dto;

import java.util.List;

/** As Unidades do Operador depois da troca, em ordem. */
public record UnitAssignmentResponse(List<Long> unitIds) {
}
