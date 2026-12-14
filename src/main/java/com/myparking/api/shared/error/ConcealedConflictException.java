package com.myparking.api.shared.error;

/**
 * Um conflito que a API responde como um {@code 500} comum, de propósito (D15, ADR 0015): o caso do
 * cadastro com um e-mail que já está em uso (RN-11). Um {@code 409 "e-mail já cadastrado"} contaria a
 * quem cadastra que aquele e-mail existe na plataforma, talvez noutra Empresa.
 *
 * <p>A resposta é idêntica à de um erro inesperado ({@code INTERNAL_ERROR}, com o {@code requestId}). O
 * {@code GlobalExceptionHandler} a trata à parte só no log: {@code WARN} sem <i>stack trace</i>, com o
 * motivo, porque não é um bug. Um {@code ERROR} acordaria alguém de madrugada à toa, e alertas falsos
 * ensinam a ignorar os verdadeiros.
 *
 * <p>A mensagem vai só para o log: nunca o e-mail (pode ser de um terceiro), só ids.
 */
public class ConcealedConflictException extends RuntimeException {

    public ConcealedConflictException(String reasonForTheLog) {
        super(reasonForTheLog);
    }
}
