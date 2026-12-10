package com.myparking.api.shared.error;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.context.request.ServletWebRequest;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O 503 que chega embrulhado: o Spring escolhe o handler pela exceção de FORA
 * ({@code CannotCreateTransactionException}), e o 503 está dentro dela.
 */
class GlobalExceptionHandlerUnavailableTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest());

    @Test
    void anUnavailableCauseInsideASpringExceptionBecomes503() {
        UnavailableException unavailable = new UnavailableException("TENANT_UNAVAILABLE",
                "Esta Empresa está indisponível no momento.", new SQLException("Connection refused"));
        Exception wrapped = new CannotCreateTransactionException("Could not open JPA EntityManager", unavailable);

        ResponseEntity<Object> response = handler.handleUnexpected(wrapped, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        ProblemDetail body = (ProblemDetail) response.getBody();
        assertThat(body.getProperties()).containsEntry("code", "TENANT_UNAVAILABLE");
        assertThat(body.getDetail()).as("nada interno para o cliente")
                .isEqualTo("Esta Empresa está indisponível no momento.");
    }

    @Test
    void anythingElseIsStillInternalError() {
        Exception wrapped = new CannotCreateTransactionException("x", new IllegalStateException("sem Empresa"));

        ResponseEntity<Object> response = handler.handleUnexpected(wrapped, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(((ProblemDetail) response.getBody()).getProperties()).containsEntry("code", "INTERNAL_ERROR");
    }
}
