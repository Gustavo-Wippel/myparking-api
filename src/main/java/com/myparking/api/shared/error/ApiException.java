package com.myparking.api.shared.error;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Exceção base dos erros CONHECIDOS da API (regras de negócio, situações previstas nos ADRs).
 *
 * <p>Estende a {@link ErrorResponseException} do Spring, que já carrega um {@link ProblemDetail}
 * (RFC 9457). Por isso o Spring sabe convertê-la em resposta sozinho; o
 * {@link GlobalExceptionHandler} só acrescenta o {@code requestId} e o log.
 *
 * <p>O {@code code} é estável e pensado para máquinas: o cliente decide o que fazer por ele, sem
 * depender do texto do {@code detail}, que é para humanos e pode mudar. Os erros específicos
 * (ex.: {@code TENANT_SUSPENDED}, ADR 0005) estendem esta classe nas tarefas que os usam.
 */
public class ApiException extends ErrorResponseException {

    private final String code;

    public ApiException(HttpStatusCode status, String code, String detail) {
        this(status, code, detail, null);
    }

    public ApiException(HttpStatusCode status, String code, String detail, Throwable cause) {
        super(status, ProblemDetail.forStatusAndDetail(status, detail), cause);
        this.code = code;
        getBody().setProperty(GlobalExceptionHandler.CODE, code);
    }

    public String getCode() {
        return code;
    }
}
