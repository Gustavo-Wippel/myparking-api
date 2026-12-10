package com.myparking.api.tenancy;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * A Empresa vem do header {@code X-Tenant-ID} (o slug). PROVISÓRIO e só nos perfis dev e test (análise
 * 001; o test é o do teste de isolamento, T6.1): qualquer um escolhe a Empresa mudando um header,
 * então isto nunca pode chegar à produção.
 * No ciclo de autenticação, dá lugar à Empresa do JWT.
 */
@Component
@Profile({"dev", "test"})
public class HeaderTenantResolver implements TenantResolver {

    public static final String HEADER = "X-Tenant-ID";

    @Override
    public Optional<String> resolve(HttpServletRequest request) {
        String value = request.getHeader(HEADER);
        return value == null || value.isBlank() ? Optional.empty() : Optional.of(value);
    }
}
