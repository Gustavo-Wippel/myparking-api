package com.myparking.api;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O servidor trabalha em UTC (análise 002, D23 e D28; plano 002, T1.1), provado num Postgres de
 * verdade e com a configuração real da aplicação.
 */
class UtcTimeIT extends AbstractIntegrationTest {

    /** 10h45min30s em Brasília (UTC-3) = 13h45min30s em UTC. */
    private static final Instant MOMENT = Instant.parse("2026-12-10T13:45:30Z");

    @Autowired
    @Qualifier("authEntityManagerFactory")
    private EntityManagerFactory auth;

    @Autowired
    @Qualifier("tenantEntityManagerFactory")
    private EntityManagerFactory tenant;

    @Autowired
    @Qualifier("authTransactionManager")
    private PlatformTransactionManager authTransactions;

    @Autowired
    private Clock clock;

    @Test
    void theJvmAndBothPersistenceUnitsRunInUtc() {
        assertThat(TimeZone.getDefault().getID()).isEqualTo("UTC");
        assertThat(auth.getProperties()).containsEntry("hibernate.jdbc.time_zone", "UTC");
        assertThat(tenant.getProperties()).containsEntry("hibernate.jdbc.time_zone", "UTC");
    }

    @Test
    void theApplicationClockIsUtcAndHasNoFractionsOfASecond() {
        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
        assertThat(clock.instant().getNano()).isZero();
    }

    /**
     * O fuso da SESSÃO do banco só muda como o horário é EXIBIDO; o instante gravado e lido é o
     * mesmo. Aqui a sessão está em Brasília de propósito: o Postgres mostra 10:45, mas o valor que
     * volta para o Java é exatamente o enviado.
     */
    @Test
    void anInstantGoesToTheDatabaseAndComesBackIdenticalEvenInAnotherSessionTimeZone() {
        new TransactionTemplate(authTransactions).executeWithoutResult(status -> {
            EntityManager em = EntityManagerFactoryUtils.getTransactionalEntityManager(auth);
            em.createNativeQuery("set local time zone 'America/Sao_Paulo'").executeUpdate();

            Object shownInSession = em.createNativeQuery("select to_char(cast(:moment as timestamptz), 'HH24:MI')")
                    .setParameter("moment", MOMENT)
                    .getSingleResult();
            Object roundTrip = em.createNativeQuery("select cast(:moment as timestamptz)", Instant.class)
                    .setParameter("moment", MOMENT)
                    .getSingleResult();

            assertThat(shownInSession).as("exibido no fuso da sessão").isEqualTo("10:45");
            assertThat(roundTrip).as("o mesmo instante, de ida e volta").isEqualTo(MOMENT);
        });
    }
}
