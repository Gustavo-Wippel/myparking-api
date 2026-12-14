package com.myparking.api;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** O envio pelo SMTP até o Mailpit e o link vindo da configuração (T3.1, RN-12). */
class MailIT extends AbstractIntegrationTest {

    @Test
    void theEmailArrivesWithTheLinkToTheConfiguredFront() {
        String to = "mail-" + UUID.randomUUID() + "@empresa.test";

        Reply sent = call(HttpMethod.POST, "/platform/test/mail?to=" + to, null, null);

        assertThat(sent.status()).isEqualTo(204);
        assertThat(lastMailTo(to)).contains(FRONT_URL + "/teste#token=token-de-teste");
    }

    /**
     * O ataque: um cliente manda {@code Host} e {@code X-Forwarded-Host} de um site dele. O cliente HTTP do
     * Java não deixa trocar o {@code Host} (é um header "restrito"), então a requisição vai escrita à mão
     * num socket, como um atacante faria.
     */
    @Test
    void aForgedHostHeaderDoesNotChangeTheLink() throws IOException {
        String to = "host-" + UUID.randomUUID() + "@empresa.test";
        Login admin = login(ADMIN_EMAIL, ADMIN_PASSWORD);

        String status = rawPost("/platform/test/mail?to=" + to, admin, "evil.com");

        assertThat(status).startsWith("HTTP/1.1 204");
        assertThat(lastMailTo(to)).contains(FRONT_URL + "/teste#token=token-de-teste").doesNotContain("evil.com");
    }

    /** Um POST cru, com o Host escolhido. Devolve a linha de status. */
    private String rawPost(String path, Login session, String host) throws IOException {
        String request = "POST " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "X-Forwarded-Host: " + host + "\r\n"
                + "X-Forwarded-Proto: https\r\n"
                + "Cookie: " + session.sessionCookie() + "; XSRF-TOKEN=" + session.csrfToken() + "\r\n"
                + "X-XSRF-TOKEN: " + session.csrfToken() + "\r\n"
                + "Content-Length: 0\r\n"
                + "Connection: close\r\n\r\n";
        try (Socket socket = new Socket("localhost", port)) {
            OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = socket.getInputStream();
            String response = new String(in.readAllBytes(), StandardCharsets.US_ASCII);
            return response.lines().findFirst().orElse("");
        }
    }
}
