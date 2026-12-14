package com.myparking.api.tenant.user;

import com.myparking.api.shared.error.ConflictException;

/** {@code 409 INVITATION_ALREADY_ACCEPTED}: o Usuário já definiu a senha, não há Convite a reenviar. */
public class InvitationAcceptedException extends ConflictException {

    public InvitationAcceptedException() {
        super("INVITATION_ALREADY_ACCEPTED",
                "Este Usuário já definiu a senha. Se ele a esqueceu, use \"Esqueci minha senha\".");
    }
}
