package com.myparking.api.tenancy;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Fora dos perfis dev e test, enquanto o JWT não existe: nenhuma requisição tem Empresa (decisão 1b da
 * T3.1). "Fechado por padrão": as rotas de Empresa respondem 400 TENANT_REQUIRED, nada forjável
 * chega à produção, e a plataforma ({@code /platform/**}) continua funcionando.
 */
@Component
@Profile("!dev & !test")
public class NoTenantResolver implements TenantResolver {

    @Override
    public Optional<String> resolve(HttpServletRequest request) {
        return Optional.empty();
    }
}
