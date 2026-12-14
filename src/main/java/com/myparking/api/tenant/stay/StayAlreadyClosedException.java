package com.myparking.api.tenant.stay;

import com.myparking.api.shared.error.ConflictException;

/**
 * {@code 409 STAY_ALREADY_CLOSED} (RN-14): Checkout de uma Estadia que já teve Checkout. É também o que
 * recebe o segundo de dois Checkouts simultâneos: ele espera a trava, relê a Estadia já encerrada e
 * cai aqui (ADR 0010).
 */
public class StayAlreadyClosedException extends ConflictException {

    public StayAlreadyClosedException() {
        super("STAY_ALREADY_CLOSED", "A Estadia já está encerrada.");
    }
}
