package com.myparking.api.shared.logging;

import com.myparking.api.tenancy.TenantFilter;
import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;
import org.slf4j.MDC;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.stereotype.Component;

/**
 * Leva o Id da requisição, a Empresa e o Usuário do MDC para a observação HTTP (plano 006, T2.2; ADR 0025).
 *
 * <p>Um {@link ObservationFilter} roda quando a observação termina, antes dos handlers: o de tracing faz o span
 * com os atributos, e o de métricas faz o {@code http.server.requests}. Nesse momento o MDC ainda está cheio,
 * porque o {@link RequestIdFilter} é o primeiro filtro ({@code HIGHEST_PRECEDENCE}) e só limpa o MDC no
 * {@code finally} dele, depois que o filtro de observação do Spring ({@code HIGHEST_PRECEDENCE + 1}) fecha a
 * observação. O {@code RequestContextObservationIT} quebra se essa ordem mudar.
 *
 * <p>A diferença entre as chaves:
 * <ul>
 *   <li><b>Baixa cardinalidade</b> ({@code tenant}): vira atributo do span e rótulo da métrica. Cada valor de
 *       rótulo é uma série nova no Prometheus, então só entra o que tem poucos valores: as Empresas, e
 *       {@code none} nas rotas sem Empresa (login, plataforma). A métrica precisa do rótulo sempre, com o
 *       mesmo conjunto de chaves.</li>
 *   <li><b>Alta cardinalidade</b> ({@code requestId}, {@code user}): só no span. Um id por requisição ou por
 *       Usuário como rótulo criaria uma série por valor e derrubaria o Prometheus (ADR 0024).</li>
 * </ul>
 *
 * <p>Só a observação HTTP do servidor recebe as chaves: as outras (o SQL, na Fase 3) ficam como estão.
 */
@Component
class RequestContextObservationFilter implements ObservationFilter {

    static final String TENANT = "tenant";
    static final String REQUEST_ID = "requestId";
    static final String USER = "user";
    /** A Empresa das rotas que não têm uma. */
    static final String NO_TENANT = "none";

    @Override
    public Observation.Context map(Observation.Context context) {
        if (!(context instanceof ServerRequestObservationContext)) {
            return context;
        }
        String tenant = MDC.get(TenantFilter.MDC_KEY);
        context.addLowCardinalityKeyValue(KeyValue.of(TENANT, tenant == null ? NO_TENANT : tenant));
        addIfPresent(context, REQUEST_ID, MDC.get(RequestIdFilter.MDC_KEY));
        addIfPresent(context, USER, MDC.get(USER)); // a chave do AuthenticatedUserMdcFilter
        return context;
    }

    private static void addIfPresent(Observation.Context context, String key, String value) {
        if (value != null) {
            context.addHighCardinalityKeyValue(KeyValue.of(key, value));
        }
    }
}
