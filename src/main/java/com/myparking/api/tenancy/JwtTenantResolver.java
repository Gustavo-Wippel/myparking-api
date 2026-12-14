package com.myparking.api.tenancy;

import com.myparking.api.shared.security.JwtIssuer;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * A Empresa vem da claim {@code tenant} do JWT da Sessão (plano 003, T4.2; ADR 0011), e de nenhum outro
 * lugar: nem header, nem parâmetro, nem caminho. A claim foi escrita pela API no login e está coberta pela
 * assinatura: mudar a Empresa no token invalida o token.
 *
 * <p>Lê o {@code SecurityContextHolder}, que o Spring Security preencheu ao conferir o token. Por isso o
 * {@link TenantFilter} roda DENTRO da cadeia do Spring Security, depois da autenticação (P7): antes dela,
 * o contexto estaria vazio, e toda requisição ficaria sem Empresa.
 *
 * <p>Sem Sessão, ou numa Sessão "Plataforma" (sem a claim), devolve vazio, e o filtro responde
 * {@code TENANT_REQUIRED}. Na prática, sem Sessão a autorização já respondeu {@code 401} antes.
 */
@Component
public class JwtTenantResolver implements TenantResolver {

    @Override
    public Optional<String> resolve(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt) {
            return Optional.ofNullable(jwt.getToken().getClaimAsString(JwtIssuer.TENANT));
        }
        return Optional.empty();
    }
}
