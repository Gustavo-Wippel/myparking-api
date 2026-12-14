package com.myparking.api.tenant.user;

import com.myparking.api.shared.error.ConflictException;

/**
 * {@code 409 ROLE_CHANGE_CONFLICT} (RN-02, RN-10): o Consultor tem Vínculo com mais de uma Empresa, e só o
 * Consultor pode ter. Para mudar o Perfil dele aqui, os outros Vínculos precisam ser revogados antes.
 */
public class RoleChangeConflictException extends ConflictException {

    public RoleChangeConflictException() {
        super("ROLE_CHANGE_CONFLICT",
                "Este Consultor tem Vínculo com outras Empresas; só o Consultor pode ter mais de um Vínculo.");
    }
}
