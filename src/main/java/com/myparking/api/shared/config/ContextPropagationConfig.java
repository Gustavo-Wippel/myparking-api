package com.myparking.api.shared.config;

import com.myparking.api.shared.logging.RequestIdFilter;
import com.myparking.api.shared.security.AuthenticatedUserMdcFilter;
import com.myparking.api.tenancy.TenantFilter;
import io.micrometer.context.ContextRegistry;
import io.micrometer.context.integration.Slf4jThreadLocalAccessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;

/**
 * O contexto da requisição segue para as outras threads (plano 006, T3.3; RF-05 e D9 da análise 006).
 *
 * <p>O problema: o MDC ({@code requestId}, {@code tenant}, {@code user}) e a observação atual (o span) vivem em
 * {@code ThreadLocal}, variáveis de uma thread só. Uma tarefa entregue a um executor roda em outra thread e não
 * enxerga nada disso: o log do envio do e-mail sairia sem {@code requestId}, e o span do envio ficaria órfão,
 * num trace próprio.
 *
 * <p>Como a biblioteca <i>context-propagation</i> resolve:
 * <ol>
 *   <li>cada {@code ThreadLocal} que deve seguir tem um "acessor" registrado no {@link ContextRegistry}: o da
 *       observação atual já vem do Micrometer (ServiceLoader); o do MDC é registrado aqui, só com as três chaves
 *       da requisição;</li>
 *   <li>na entrega da tarefa, o {@link ContextPropagatingTaskDecorator} tira uma "foto" (snapshot) dos valores na
 *       thread de quem entregou;</li>
 *   <li>na thread do executor, ele aplica a foto antes da tarefa e devolve os valores anteriores depois. A thread
 *       volta ao pool limpa: a próxima tarefa não herda o {@code requestId} nem o span desta.</li>
 * </ol>
 *
 * <p>O Spring Boot aplica o {@link TaskDecorator} do contexto ao {@code applicationTaskExecutor}. O executor que
 * cria os pools das Empresas não é do Spring, então o {@code TenantRoutingDataSource} usa a mesma foto à mão.
 * O {@code TenantContext} (a Empresa da requisição) fica de fora de propósito: quem precisa da Empresa em outra
 * thread a recebe como parâmetro, e não por herança (o isolamento entre Empresas não depende de propagação).
 */
@Configuration(proxyBeanMethods = false)
public class ContextPropagationConfig {

    /** As chaves do MDC que seguem a requisição para as outras threads. */
    static final String[] PROPAGATED_MDC_KEYS = {
            RequestIdFilter.MDC_KEY, TenantFilter.MDC_KEY, AuthenticatedUserMdcFilter.MDC_KEY};

    /**
     * O acessor do MDC tem uma chave fixa ({@code cp.slf4j}); registrar de novo substitui o anterior, então
     * vários contextos do Spring na mesma JVM (os testes) não somam acessores.
     */
    public static void registerMdcAccessor() {
        ContextRegistry.getInstance().registerThreadLocalAccessor(new Slf4jThreadLocalAccessor(PROPAGATED_MDC_KEYS));
    }

    @Bean
    TaskDecorator contextPropagatingTaskDecorator() {
        registerMdcAccessor();
        return new ContextPropagatingTaskDecorator();
    }
}
