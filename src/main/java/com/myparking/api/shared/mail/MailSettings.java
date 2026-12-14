package com.myparking.api.shared.mail;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.Set;

/**
 * O remetente e o endereço do front ({@code myparking.mail.*}, T3.1).
 *
 * <p><b>Por que o endereço do front vem da configuração</b> (RN-12; OWASP Forgot Password Cheat Sheet:
 * "Don't rely on the Host header while creating the reset URLs"). O header {@code Host} quem escreve é o
 * cliente. Se o link do e-mail fosse montado com ele, um atacante pediria a redefinição da senha da
 * vítima mandando {@code Host: site-do-atacante.com}: a vítima receberia um e-mail verdadeiro do
 * MyParking com um link para o atacante, e o token iria junto no clique. É a <i>Host header injection</i>.
 *
 * <p>A validação roda na subida (fail fast), como a do {@code JwtProperties}: sem um endereço válido,
 * a API não sobe, em vez de mandar e-mails com links quebrados.
 *
 * @param from     o remetente, como {@code MyParking <nao-responda@dominio>}
 * @param frontUrl a raiz do front, base de todo link: https (http só no localhost), sem query nem fragmento
 */
@ConfigurationProperties("myparking.mail")
public record MailSettings(String from, URI frontUrl) {

    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1");

    public MailSettings {
        if (from == null || from.isBlank()) {
            throw new IllegalStateException("myparking.mail.from (MAIL_FROM) não definido");
        }
        try {
            new InternetAddress(from, true);
        } catch (AddressException e) {
            throw new IllegalStateException("myparking.mail.from (MAIL_FROM) não é um endereço de e-mail válido");
        }
        if (frontUrl == null || frontUrl.toString().isBlank()) {
            throw new IllegalStateException("FRONT_URL não definida: é a base dos links dos e-mails");
        }
        if (!frontUrl.isAbsolute() || frontUrl.getHost() == null || frontUrl.getRawUserInfo() != null
                || frontUrl.getRawQuery() != null || frontUrl.getRawFragment() != null) {
            throw new IllegalStateException("FRONT_URL precisa ser um endereço completo, como https://app.dominio.com,"
                    + " sem usuário, query ou fragmento");
        }
        boolean local = LOCAL_HOSTS.contains(frontUrl.getHost());
        if (!"https".equals(frontUrl.getScheme()) && !(local && "http".equals(frontUrl.getScheme()))) {
            throw new IllegalStateException("FRONT_URL precisa usar https (http só no localhost): o link leva um token");
        }
    }
}
