package com.myparking.api.shared.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Correlation id de cada requisição (D14).
 *
 * <p>Reaproveita o header {@code X-Request-ID} quando ele é recebido e válido (veio, por exemplo,
 * do load balancer ou de outro serviço); senão, gera um UUID. O valor:
 * <ul>
 *   <li>vai para o MDC, e por isso aparece em TODA linha de log escrita durante a requisição;</li>
 *   <li>volta para o cliente no header {@code X-Request-ID} da resposta.</li>
 * </ul>
 *
 * <p>Também registra uma linha de access log por requisição: método, caminho, status e duração.
 * Nunca loga headers, query string nem corpo, que podem conter senhas e tokens.
 *
 * <p>Roda antes de qualquer outro filtro ({@code HIGHEST_PRECEDENCE}), para que os próximos
 * (o filtro da Empresa, a segurança) já tenham o requestId nos seus logs.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-ID";
    public static final String MDC_KEY = "requestId";

    /**
     * Lista permitida: letras, dígitos, ponto, sublinhado e hífen, até 64 caracteres. Aceita UUIDs
     * e os formatos comuns de load balancers. Barra quebras de linha (que permitiriam forjar linhas
     * de log, a "log injection") e valores enormes.
     */
    private static final Pattern VALID_REQUEST_ID = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String requestId = resolveRequestId(request.getHeader(HEADER));
        long start = System.nanoTime();

        MDC.put(MDC_KEY, requestId);
        // Antes de seguir a cadeia: depois que o corpo começa a ser enviado, headers não mudam mais.
        response.setHeader(HEADER, requestId);

        boolean failed = false;
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException e) {
            // Exceção que ninguém tratou: o status ainda pode estar 200 neste ponto, mas a resposta
            // será um erro. (A partir da T1.4, o GlobalExceptionHandler trata tudo antes de chegar aqui.)
            failed = true;
            throw e;
        } finally {
            long durationMs = (System.nanoTime() - start) / 1_000_000;
            int status = failed ? HttpServletResponse.SC_INTERNAL_SERVER_ERROR : response.getStatus();
            log.info("{} {} -> {} ({} ms)", request.getMethod(), request.getRequestURI(), status, durationMs);
            // O Tomcat reaproveita threads: sem esta limpeza, a próxima requisição atendida por esta
            // thread herdaria as anotações desta. clear() e não remove(requestId): este é o primeiro
            // filtro a entrar e o último a sair, então limpa o MDC INTEIRO, inclusive o "tenant" que o
            // TenantFilter deixou de propósito para aparecer na linha acima (decisão 3b da T3.1).
            MDC.clear();
        }
    }

    private static String resolveRequestId(String received) {
        if (received != null && VALID_REQUEST_ID.matcher(received).matches()) {
            return received;
        }
        return UUID.randomUUID().toString();
    }
}
