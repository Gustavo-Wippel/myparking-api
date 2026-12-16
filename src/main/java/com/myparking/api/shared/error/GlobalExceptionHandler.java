package com.myparking.api.shared.error;

import com.myparking.api.shared.logging.RequestIdFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Ponto central que transforma QUALQUER exceção de um controller em {@link ProblemDetail}
 * (RFC 9457, ADR 0005).
 *
 * <p>Estende o {@link ResponseEntityExceptionHandler} do Spring, que já converte as exceções do
 * próprio Spring MVC (JSON malformado, método não suportado, rota inexistente...). Todas elas,
 * as nossas {@link ApiException} e os erros inesperados passam por
 * {@link #handleExceptionInternal}, onde acrescentamos o {@code code} e o {@code requestId} e
 * fazemos o log: um único lugar para o formato e a política de log.
 *
 * <p>Política de log:
 * <ul>
 *   <li>500 (erro inesperado, ou seja, um bug): ERROR com o stack trace completo;</li>
 *   <li>demais (4xx, 501, 503...: situações conhecidas): uma linha WARN com status, code e
 *       detail. Na validação, só os NOMES dos campos, nunca os valores enviados.</li>
 * </ul>
 * O stack trace nunca vai para a resposta: ele revela classes, bibliotecas e versões.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    public static final String CODE = "code";
    public static final String REQUEST_ID = "requestId";
    public static final String ERRORS = "errors";

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** Um campo inválido: o caminho no estilo Java ({@code brandId}, {@code itens[0].nome}) e a mensagem. */
    public record FieldViolation(String field, String message) {
    }

    /** Bean Validation ({@code @Valid}) falhou no corpo da requisição: 400 com a lista de campos. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                  HttpHeaders headers,
                                                                  HttpStatusCode status,
                                                                  WebRequest request) {
        List<FieldViolation> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldViolation(error.getField(), error.getDefaultMessage()))
                .toList();

        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, "A requisição tem campos inválidos.");
        body.setProperty(CODE, "VALIDATION_ERROR");
        body.setProperty(ERRORS, errors);
        return handleExceptionInternal(ex, body, headers, status, request);
    }

    /**
     * Uma restrição do Bean Validation num parâmetro do método ({@code @Size} num {@code @RequestParam}, por
     * exemplo o {@code q} da lista de Empresas) falhou. Desde o Spring 6.1, o Spring MVC valida esses parâmetros
     * sozinho e lança {@link HandlerMethodValidationException}; sem este tratamento, a resposta seria o 400 padrão,
     * sem o {@code code} e sem os campos. O mesmo formato da validação do corpo, com o nome do parâmetro.
     */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
                                                                            HttpHeaders headers,
                                                                            HttpStatusCode status,
                                                                            WebRequest request) {
        List<FieldViolation> errors = ex.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> new FieldViolation(result.getMethodParameter().getParameterName(),
                                error.getDefaultMessage())))
                .toList();
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, "A requisição tem parâmetros inválidos.");
        body.setProperty(CODE, "VALIDATION_ERROR");
        body.setProperty(ERRORS, errors);
        return handleExceptionInternal(ex, body, headers, status, request);
    }

    /**
     * Parâmetro de URL com tipo errado: {@code ?status=XYZ}, um {@code {id}} que não é UUID. Mesmo
     * formato da validação do corpo; a mensagem cita o nome do parâmetro e, num enum, os valores
     * aceitos, mas nunca o valor recebido (ele iria para o log como veio).
     */
    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex,
                                                        HttpHeaders headers,
                                                        HttpStatusCode status,
                                                        WebRequest request) {
        Class<?> type = ex.getRequiredType();
        String message = type != null && type.isEnum()
                ? "Valor inválido. Aceitos: " + Arrays.stream(type.getEnumConstants())
                        .map(String::valueOf).collect(Collectors.joining(", ")) + "."
                : "Valor inválido.";
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, "A requisição tem parâmetros inválidos.");
        body.setProperty(CODE, "VALIDATION_ERROR");
        body.setProperty(ERRORS, List.of(new FieldViolation(ex.getPropertyName(), message)));
        return handleExceptionInternal(ex, body, headers, status, request);
    }

    /** Corpo ausente, JSON quebrado ou tipo errado (ex.: texto num campo numérico). */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
                                                                  HttpHeaders headers,
                                                                  HttpStatusCode status,
                                                                  WebRequest request) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status,
                "O corpo da requisição está ausente ou não é um JSON válido.");
        body.setProperty(CODE, "MALFORMED_REQUEST");
        return handleExceptionInternal(ex, body, headers, status, request);
    }

    /** Operação recusada pelo estado atual do recurso (ex.: TENANT_STATUS_CONFLICT): 409. */
    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<Object> handleConflict(ConflictException ex, WebRequest request) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        body.setProperty(CODE, ex.getCode());
        return handleExceptionInternal(ex, body, new HttpHeaders(), HttpStatus.CONFLICT, request);
    }

    /** Recurso indisponível agora (ex.: TENANT_UNAVAILABLE, banco da Empresa fora do ar): 503. */
    @ExceptionHandler(UnavailableException.class)
    public ResponseEntity<Object> handleUnavailable(UnavailableException ex, WebRequest request) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
        body.setProperty(CODE, ex.getCode());
        return handleExceptionInternal(ex, body, new HttpHeaders(), HttpStatus.SERVICE_UNAVAILABLE, request);
    }

    private static <T extends Throwable> T findCause(Throwable ex, Class<T> type) {
        for (Throwable current = ex; current != null; current = current.getCause()) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return null;
    }

    /**
     * {@code 403 ACCESS_DENIED} vindo do {@code @PreAuthorize} (P4): a Sessão vale, mas o Perfil não permite a
     * ação (RN-14). O {@code @PreAuthorize} recusa DENTRO do Spring MVC, com uma
     * {@code AuthorizationDeniedException} (uma {@link AccessDeniedException}); sem este tratamento, o
     * {@link #handleUnexpected} a pegaria e responderia {@code 500}. A mesma resposta do
     * {@code ActionNotAllowedException} das recusas da cadeia de filtros.
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex, WebRequest request) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN,
                "Você não tem permissão para esta ação.");
        body.setProperty(CODE, "ACCESS_DENIED");
        return handleExceptionInternal(ex, body, new HttpHeaders(), HttpStatus.FORBIDDEN, request);
    }

    /** Um 500 de propósito (ConcealedConflictException): a mesma resposta de um erro inesperado. */
    @ExceptionHandler(ConcealedConflictException.class)
    public ResponseEntity<Object> handleConcealed(ConcealedConflictException ex, WebRequest request) {
        return handleExceptionInternal(ex, internalError(), new HttpHeaders(), HttpStatus.INTERNAL_SERVER_ERROR,
                request);
    }

    /**
     * Qualquer exceção que ninguém previu. O {@code @ExceptionHandler} mais específico sempre vence,
     * então este só pega o que não tem tratamento próprio (nosso ou do Spring).
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        // Um 503 embrulhado pelo Spring (ex.: CannotCreateTransactionException com a falha do banco
        // da Empresa dentro). O Spring escolhe o handler pela exceção de FORA, e este, de Exception,
        // sempre combina com ela; por isso a causa é procurada aqui.
        UnavailableException unavailable = findCause(ex, UnavailableException.class);
        if (unavailable != null) {
            return handleUnavailable(unavailable, request);
        }
        return handleExceptionInternal(ex, internalError(), new HttpHeaders(), HttpStatus.INTERNAL_SERVER_ERROR,
                request);
    }

    private static ProblemDetail internalError() {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "Erro interno inesperado. Informe o requestId ao suporte.");
        body.setProperty(CODE, "INTERNAL_ERROR");
        return body;
    }

    /** Funil por onde passam todas as respostas de erro: completa o ProblemDetail e faz o log. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
                                                             HttpStatusCode status, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, status, request);
        // null: a resposta já tinha começado a ser enviada, não há o que fazer.
        if (response != null && response.getBody() instanceof ProblemDetail problem) {
            if (problem.getProperties() == null || !problem.getProperties().containsKey(CODE)) {
                problem.setProperty(CODE, defaultCode(status));
            }
            problem.setProperty(REQUEST_ID, MDC.get(RequestIdFilter.MDC_KEY));
            logError(ex, problem, status);
        }
        return response;
    }

    /** Código para os erros genéricos do Spring: derivado do status (NOT_FOUND, METHOD_NOT_ALLOWED...). */
    private static String defaultCode(HttpStatusCode status) {
        if (status.value() == HttpStatus.INTERNAL_SERVER_ERROR.value()) {
            return "INTERNAL_ERROR";
        }
        HttpStatus known = HttpStatus.resolve(status.value());
        return known != null ? known.name() : "HTTP_" + status.value();
    }

    private static void logError(Exception ex, ProblemDetail problem, HttpStatusCode status) {
        Object code = problem.getProperties().get(CODE);
        if (ex instanceof ConcealedConflictException) {
            // Não é bug: WARN, sem stack trace (veja a ConcealedConflictException).
            log.warn("{} {} (conflito respondido como erro interno, ADR 0015): {}", status.value(), code,
                    ex.getMessage());
            return;
        }
        if (status.value() == HttpStatus.INTERNAL_SERVER_ERROR.value()) {
            log.error("{} {}: {}", status.value(), code, ex.getMessage(), ex);
            return;
        }
        if (problem.getProperties().get(ERRORS) instanceof List<?> errors && !errors.isEmpty()) {
            List<String> fields = errors.stream()
                    .map(e -> e instanceof FieldViolation v ? v.field() : String.valueOf(e))
                    .toList();
            log.warn("{} {}: {} campos={}", status.value(), code, problem.getDetail(), fields);
            return;
        }
        if (ex instanceof UnavailableException && ex.getCause() != null) {
            // Para o cliente, "indisponível"; para quem opera, o motivo (banco recusou, timeout...).
            log.warn("{} {}: {} causa={}", status.value(), code, problem.getDetail(), rootCause(ex));
            return;
        }
        log.warn("{} {}: {}", status.value(), code, problem.getDetail());
    }

    private static String rootCause(Throwable ex) {
        Throwable root = ex;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.toString();
    }
}
