package com.myparking.api.platform.auth.dto;

import com.myparking.api.platform.auth.LoginService.TenantChoice;

import java.time.Instant;
import java.util.List;

/**
 * A resposta do primeiro passo quando há o que escolher (RN-06). O front mostra as opções e manda a
 * escolhida com o tíquete para {@code POST /auth/login/tenant}.
 *
 * <p>O tíquete aparece no corpo (o JavaScript o lê), diferente do JWT: vale 2 minutos, uma vez, e só serve
 * para abrir uma Sessão entre as opções desta lista.
 *
 * @param platform se a "Plataforma" é uma opção (só para o Admin); escolhida mandando {@code tenant} nulo
 * @param tenants  as Empresas ACTIVE, em ordem de nome
 */
public record TenantChoiceResponse(String ticket, Instant expiresAt, boolean platform, List<Option> tenants) {

    /** Uma Empresa na lista: o slug, que vai de volta na escolha, e o nome, para mostrar. */
    public record Option(String slug, String name) {
    }

    public static TenantChoiceResponse of(TenantChoice choice) {
        return new TenantChoiceResponse(choice.ticket(), choice.expiresAt(), choice.platform(),
                choice.tenants().stream().map(t -> new Option(t.slug(), t.name())).toList());
    }

    /** Nunca imprime o tíquete. */
    @Override
    public String toString() {
        return "TenantChoiceResponse[ticket=***, platform=" + platform + ", tenants=" + tenants.size() + "]";
    }
}
