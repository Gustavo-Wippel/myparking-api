package com.myparking.api.shared.error;

/**
 * Um recurso que existe, mas não pode atender agora (T3.3b): o {@link GlobalExceptionHandler}
 * responde {@code 503} com o {@code code}. Como a {@link ConflictException}, não conhece HTTP.
 *
 * <p>Costuma chegar EMBRULHADA: quando o banco de uma Empresa falha, o Spring entrega uma
 * {@code CannotCreateTransactionException} com esta exceção lá dentro. Por isso o handler a procura
 * na cadeia de causas. A mensagem vai para o cliente: nada interno nela.
 */
public class UnavailableException extends RuntimeException {

    private final String code;

    public UnavailableException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
