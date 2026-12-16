package com.myparking.api.shared.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Tempo mínimo de resposta (RN-05, ADR 0015): as operações que poderiam revelar se um e-mail existe
 * (login, "esqueci minha senha", cadastro) levam pelo menos 200 ms, com ou sem erro.
 *
 * <p><b>O ataque de tempo.</b> Mesmo com a mesma mensagem, o cronômetro pode denunciar: "e-mail não
 * existe" volta logo, "senha errada" demora o tempo do Argon2. O {@code DaoAuthenticationProvider} já
 * calcula um hash falso para o e-mail inexistente; o tempo mínimo cobre o resto (uma consulta a mais, o
 * bloqueio, um e-mail enviado ou não). Ele precisa de folga acima do tempo normal da operação: se o
 * caminho lento passar de 200 ms, a diferença volta a aparecer.
 *
 * <p>Mede com {@link System#nanoTime()}, e não com o {@code Clock} da aplicação: o {@code Clock} anda de
 * segundo em segundo (ClockConfig), e o {@code nanoTime} é o relógio certo para medir intervalos (não
 * volta para trás se o relógio do sistema for ajustado).
 *
 * <p>Custo: a thread fica parada até completar o tempo. Aceito para três endpoints de baixo volume.
 */
@Component
public class MinimumResponseTime {

    private final Duration minimum;

    public MinimumResponseTime(@Value("${myparking.auth.minimum-response-time:200ms}") Duration minimum) {
        this.minimum = minimum;
    }

    /** Executa a ação e só devolve (ou lança a exceção dela) depois do tempo mínimo. */
    public <T> T apply(Supplier<T> action) {
        long start = System.nanoTime();
        try {
            return action.get();
        } finally {
            waitUntilMinimum(start);
        }
    }

    /** O mesmo, para ações sem retorno. */
    public void apply(Runnable action) {
        apply(() -> {
            action.run();
            return null;
        });
    }

    private void waitUntilMinimum(long start) {
        long remaining = minimum.toNanos() - (System.nanoTime() - start);
        if (remaining > 0) {
            try {
                Thread.sleep(Duration.ofNanos(remaining));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
