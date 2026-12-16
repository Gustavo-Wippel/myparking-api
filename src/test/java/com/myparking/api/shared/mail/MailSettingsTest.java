package com.myparking.api.shared.mail;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A validação do remetente e do endereço do front na subida (T3.1). */
class MailSettingsTest {

    private static final String FROM = "MyParking <nao-responda@myparking.test>";

    @ParameterizedTest
    @ValueSource(strings = {"https://app.myparking.com", "https://app.myparking.com/base", "http://localhost:5173",
            "http://127.0.0.1:5173"})
    void acceptsHttpsAndLocalHttp(String url) {
        assertThatCode(() -> new MailSettings(FROM, URI.create(url))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://app.myparking.com", "ftp://app.myparking.com", "app.myparking.com",
            "/definir-senha", "https://app.myparking.com/?x=1", "https://app.myparking.com/#x",
            "https://user@app.myparking.com", ""})
    void refusesAnythingElse(String url) {
        assertThatThrownBy(() -> new MailSettings(FROM, URI.create(url)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("FRONT_URL");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "não é e-mail", "MyParking <sem-arroba>"})
    void refusesAnInvalidSender(String from) {
        assertThatThrownBy(() -> new MailSettings(from, URI.create("https://app.myparking.com")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("myparking.mail.from");
    }
}
