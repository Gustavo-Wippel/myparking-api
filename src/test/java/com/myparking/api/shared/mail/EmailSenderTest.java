package com.myparking.api.shared.mail;

import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** O link e o envio (T3.1, RN-12). O caminho pelo SMTP de verdade está no {@code MailIT}. */
class EmailSenderTest {

    private static final MailSettings SETTINGS =
            new MailSettings("MyParking <nao-responda@myparking.test>", URI.create("https://app.myparking.com/base"));

    @Test
    void theLinkIsTheConfiguredFrontWithTheTokenInTheFragment() {
        EmailSender sender = new EmailSender(smtp("localhost"), SETTINGS, ObservationRegistry.NOOP);

        URI link = sender.link("/definir-senha", "abc-123_XYZ");

        assertThat(link).hasToString("https://app.myparking.com/base/definir-senha#token=abc-123_XYZ");
        assertThat(link.getRawQuery()).as("o token não vai na query").isNull();
    }

    @Test
    void sendsFromTheConfiguredSender() {
        Capturing smtp = new Capturing();
        new EmailSender(smtp, SETTINGS, ObservationRegistry.NOOP).send("gestor@empresa.test", "Assunto", "Corpo");

        assertThat(smtp.sent).singleElement().satisfies(message -> {
            assertThat(message.getFrom()).isEqualTo("MyParking <nao-responda@myparking.test>");
            assertThat(message.getTo()).containsExactly("gestor@empresa.test");
            assertThat(message.getSubject()).isEqualTo("Assunto");
            assertThat(message.getText()).isEqualTo("Corpo");
        });
    }

    @Test
    void aFailureGoesBackToTheCaller() {
        JavaMailSenderImpl broken = new JavaMailSenderImpl() {
            @Override
            public void send(SimpleMailMessage... messages) {
                throw new MailSendException("servidor fora do ar");
            }
        };
        broken.setHost("localhost");

        assertThatThrownBy(() -> new EmailSender(broken, SETTINGS, ObservationRegistry.NOOP).send("a@b.test", "Assunto", "Corpo"))
                .isInstanceOf(MailSendException.class);
    }

    @Test
    void withoutAnSmtpHostTheApiDoesNotStart() {
        assertThatThrownBy(() -> new EmailSender(smtp(""), SETTINGS, ObservationRegistry.NOOP))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("MAIL_HOST");
    }

    private static JavaMailSenderImpl smtp(String host) {
        JavaMailSenderImpl smtp = new JavaMailSenderImpl();
        smtp.setHost(host);
        return smtp;
    }

    /** Guarda as mensagens em vez de enviá-las. */
    private static final class Capturing extends JavaMailSenderImpl {
        final List<SimpleMailMessage> sent = new ArrayList<>();

        Capturing() {
            setHost("localhost");
        }

        @Override
        public void send(SimpleMailMessage... messages) {
            sent.addAll(List.of(messages));
        }
    }
}
