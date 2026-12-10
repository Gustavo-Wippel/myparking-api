package com.myparking.api.shared.security;

import com.myparking.api.shared.error.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Protege {@code /platform/**} com a chave provisória da plataforma ({@code X-Platform-Key}),
 * até o login do Admin da plataforma existir (análise 001, D12). Sem a chave certa: 401
 * {@code PLATFORM_KEY_INVALID} (P4).
 *
 * <p><b>Erro no formato padrão.</b> Um filtro roda ANTES do Spring MVC, então uma exceção lançada
 * aqui não chega ao {@code @RestControllerAdvice}. Em vez de lançar, o filtro entrega a exceção ao
 * {@link HandlerExceptionResolver} do Spring MVC, o mesmo caminho que leva ao
 * {@code GlobalExceptionHandler}: o 401 sai com {@code code}, {@code requestId} e log, como os outros.
 *
 * <p><b>Comparação em tempo constante.</b> Um {@code equals} para no primeiro caractere diferente,
 * e o tempo de resposta revelaria quantos caracteres iniciais estão certos (<i>timing attack</i>).
 * Aqui os dois lados viram SHA-256 (32 bytes sempre) e {@link MessageDigest#isEqual} percorre tudo.
 * Comparar hashes também esconde o tamanho da chave. O filtro nem guarda a chave: só o hash dela.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // logo depois do RequestIdFilter: a recusa já sai com requestId
public class PlatformKeyFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Platform-Key";
    static final String PROTECTED_PREFIX = "/platform";
    static final int MIN_KEY_LENGTH = 32;

    private final byte[] expectedKeyHash;
    private final HandlerExceptionResolver exceptionResolver;

    public PlatformKeyFilter(@Value("${myparking.platform.key}") String platformKey,
                             // Há mais de um HandlerExceptionResolver no contexto; este é o do Spring MVC.
                             @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        if (platformKey == null || platformKey.isBlank() || platformKey.length() < MIN_KEY_LENGTH) {
            // Sem o valor na mensagem: só a regra.
            throw new IllegalStateException("myparking.platform.key (PLATFORM_KEY) precisa ter ao menos "
                    + MIN_KEY_LENGTH + " caracteres");
        }
        this.expectedKeyHash = sha256(platformKey);
        this.exceptionResolver = exceptionResolver;
    }

    /**
     * Só filtra {@code /platform} e o que vem abaixo dele. O caminho vem do servlet path, que o
     * Tomcat já entregou DECODIFICADO e normalizado: {@code /%70latform}, {@code /platform;x=1} ou
     * {@code /x/../platform} não escapam do filtro chegando ao controller por outro nome.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = pathWithinApplication(request);
        return !(path.equals(PROTECTED_PREFIX) || path.startsWith(PROTECTED_PREFIX + "/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String received = request.getHeader(HEADER);
        if (received == null || received.isBlank()) {
            reject(request, response, "Chave da plataforma ausente.");
            return;
        }
        if (!MessageDigest.isEqual(expectedKeyHash, sha256(received))) {
            reject(request, response, "Chave da plataforma inválida.");
            return;
        }
        chain.doFilter(request, response);
    }

    /** Desvia para o tratamento de erros do Spring MVC. A cadeia NÃO continua: o controller não roda. */
    private void reject(HttpServletRequest request, HttpServletResponse response, String detail) throws IOException {
        ApiException exception = new ApiException(HttpStatus.UNAUTHORIZED, "PLATFORM_KEY_INVALID", detail);
        if (exceptionResolver.resolveException(request, response, null, exception) == null) {
            // Não deveria acontecer; garante o 401 mesmo assim, ainda que fora do formato.
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
        }
    }

    private static String pathWithinApplication(HttpServletRequest request) {
        String pathInfo = request.getPathInfo();
        return pathInfo == null ? request.getServletPath() : request.getServletPath() + pathInfo;
    }

    private static byte[] sha256(String value) {
        try {
            // Uma instância por chamada: MessageDigest guarda estado e não é thread-safe.
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponível na JVM", e); // obrigatório em toda JVM
        }
    }
}
