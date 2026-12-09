package com.myparking.api.tenancy;

import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Empresas que esta instância deu como indisponíveis, SÓ EM MEMÓRIA (ADR 0006): o cadastro continua
 * dizendo ACTIVE, e a próxima inicialização começa do zero. Hoje, por falha na verificação de
 * integridade (T3.3b); na T3.4, também por falha nas migrations.
 *
 * <p>Uma queda do banco NÃO entra aqui (decisão a da T3.3b): cada requisição tenta de novo, e a
 * Empresa volta assim que o banco volta.
 */
@Component
public class TenantAvailability {

    private final Set<String> unavailable = ConcurrentHashMap.newKeySet();

    public void markUnavailable(String slug) {
        unavailable.add(slug);
    }

    public boolean isAvailable(String slug) {
        return !unavailable.contains(slug);
    }
}
