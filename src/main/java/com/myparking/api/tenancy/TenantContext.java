package com.myparking.api.tenancy;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * A Empresa da requisição em andamento (o slug), guardada num {@link ThreadLocal}.
 *
 * <p><b>Por que ThreadLocal:</b> no Tomcat, uma requisição é atendida do começo ao fim por uma
 * thread. Um ThreadLocal é uma variável com um valor separado por thread: o que a requisição da
 * demo-a guarda aqui não é visto pela requisição da demo-b, que roda noutra thread ao mesmo tempo.
 * Assim, o roteamento (T3.3) descobre a Empresa sem que ela seja passada de método em método.
 *
 * <p><b>O risco:</b> o Tomcat REAPROVEITA threads (pool). Um valor esquecido aqui é herdado pela
 * próxima requisição atendida pela mesma thread, que passaria a ler o banco de OUTRA Empresa. Por
 * isso só o {@link TenantFilter} escreve aqui, e ele sempre limpa no {@code finally}.
 *
 * <p>Fora de uma requisição (tarefas agendadas, outras threads), o contexto está vazio, a não ser
 * que alguém o defina e limpe explicitamente (ADR 0002: sem Empresa, nada de banco de Empresa).
 */
public final class TenantContext {

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    /** A Empresa da requisição atual, se houver. */
    public static Optional<String> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    /**
     * Executa uma ação no banco de uma Empresa fora de uma rota de Empresa: a Plataforma cadastrando o
     * Gestor (T3.2) ou o login lendo o Perfil (T4.1). Ao fim, a thread volta ao que era, mesmo com
     * exceção. Dentro da MESMA Empresa, só executa; com OUTRA Empresa já na thread, recusa: uma ação nunca
     * troca de banco no meio (isolamento entre tenants).
     */
    public static <T> T callAs(String slug, Supplier<T> action) {
        String previous = CURRENT.get();
        if (previous != null && !previous.equals(slug)) {
            throw new IllegalStateException("a thread já está na Empresa " + previous + "; não troca para " + slug);
        }
        CURRENT.set(slug);
        try {
            return action.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            }
        }
    }

    static void set(String slug) {
        CURRENT.set(slug);
    }

    /** {@code remove()}, e não {@code set(null)}: tira a entrada da thread em vez de guardar um nulo. */
    static void clear() {
        CURRENT.remove();
    }
}
