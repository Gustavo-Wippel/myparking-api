package com.myparking.api.shared.error;

/**
 * Uma operação de negócio recusada pelo estado atual de um recurso (decisão 2b da T2.6): o
 * domínio lança, o {@link GlobalExceptionHandler} responde {@code 409} com o {@code code}.
 *
 * <p>Diferente da {@link ApiException}, esta classe não conhece HTTP: uma entidade pode lançá-la
 * sem depender da camada web. A mensagem vai para o cliente como {@code detail}, então não pode
 * conter nada interno (SQL, senhas, nomes de classe).
 */
public class ConflictException extends RuntimeException {

    private final String code;

    public ConflictException(String code, String message) {
        this(code, message, null);
    }

    public ConflictException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
