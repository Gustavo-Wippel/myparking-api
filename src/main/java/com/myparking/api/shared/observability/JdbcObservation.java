package com.myparking.api.shared.observability;

import io.micrometer.observation.ObservationRegistry;
import net.ttddyy.dsproxy.support.ProxyDataSourceBuilder;
import net.ttddyy.observation.tracing.DataSourceObservationListener;
import net.ttddyy.observation.tracing.JdbcObservationDocumentation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.EnumSet;
import java.util.function.Supplier;

/**
 * O único lugar que põe o proxy de observação na frente de um {@link DataSource} (plano 006, T3.1; ADR 0026).
 * Ele é usado pelos pools das Empresas ({@code tenant-<slug>}), pelo autenticador ({@code auth}) e pelo
 * provisionador ({@code provisioner}), e nunca pelo roteador.
 *
 * <p>Por baixo: o datasource-proxy devolve uma {@code Connection} e um {@code Statement} "de mentira", que
 * repassam cada chamada ao objeto real e avisam o {@link DataSourceObservationListener} antes e depois. O
 * listener abre uma observação para a conexão (do {@code getConnection} ao {@code close}) e outra para cada
 * consulta, e o handler de tracing faz delas spans filhos do span da requisição.
 *
 * <p>O que vai para o span:
 * <ul>
 *   <li>o nome do proxy em {@code jdbc.datasource.name}: a Empresa da consulta aparece na cascata;</li>
 *   <li>o texto da consulta com {@code ?} em {@code jdbc.query[n]};</li>
 *   <li>nunca os valores dos parâmetros ({@code jdbc.params[n]} desligado), que levariam placas, e-mails e
 *       nomes para o Tempo (RN-02 da análise 006).</li>
 * </ul>
 * As observações de leitura do resultado ({@code RESULT_SET}) ficam de fora: seria um span a mais por consulta,
 * sem informação nova para quem investiga.
 */
@Component
public class JdbcObservation {

    private final DataSourceObservationListener listener;

    @Autowired
    public JdbcObservation(ObjectProvider<ObservationRegistry> registry) {
        this(() -> registry.getIfAvailable(() -> ObservationRegistry.NOOP));
    }

    private JdbcObservation(Supplier<ObservationRegistry> registry) {
        this.listener = new DataSourceObservationListener(registry);
        listener.setIncludeParameterValues(false);
        listener.setSupportedTypes(EnumSet.of(JdbcObservationDocumentation.CONNECTION, JdbcObservationDocumentation.QUERY));
    }

    /** Para os testes de unidade, que montam as classes à mão: com {@link ObservationRegistry#NOOP}, nada é observado. */
    public static JdbcObservation with(ObservationRegistry registry) {
        return new JdbcObservation(() -> registry);
    }

    /** O {@code target} com o proxy na frente; {@code name} é o que o span mostra em {@code jdbc.datasource.name}. */
    public DataSource observe(DataSource target, String name) {
        return ProxyDataSourceBuilder.create(target)
                .name(name)
                .listener(listener)
                .methodListener(listener)
                .build();
    }
}
