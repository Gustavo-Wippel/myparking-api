package com.myparking.api.shared.id;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.UUID;

/**
 * Gera UUIDs versão 7 (RFC 9562, seção 5.7) quando a aplicação precisa do id ANTES de gravar.
 *
 * <p>Por que não o {@code @UuidGenerator} do Hibernate, como no {@code Tenant}: o id do Usuário nasce
 * no autenticador e é gravado primeiro no banco da Empresa (RN-19, ordem "segura na falha"). Duas
 * unidades de persistência, dois bancos: o id tem de existir antes das duas gravações.
 *
 * <p>Formato: 48 bits com os milissegundos desde 1970 (por isso ids novos vão para o fim do índice,
 * como num sequencial), 4 bits de versão ({@code 7}), 2 bits de variante ({@code 10}) e 74 bits
 * aleatórios. Dois ids no mesmo milissegundo não têm ordem garantida entre si (a RFC permite isso).
 */
public final class UuidV7 {

    private static final SecureRandom RANDOM = new SecureRandom();

    private UuidV7() {
    }

    public static UUID next() {
        return next(Clock.systemUTC());
    }

    static UUID next(Clock clock) {
        long millis = clock.millis();
        long randA = RANDOM.nextLong();
        long randB = RANDOM.nextLong();
        long mostSignificant = (millis << 16) | 0x7000L | (randA & 0x0FFFL);
        long leastSignificant = (randB & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L;
        return new UUID(mostSignificant, leastSignificant);
    }
}
