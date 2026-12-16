package com.myparking.api.shared.mail;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

/**
 * Envia os e-mails da API (Convite, redefinição de senha) e monta os links deles (T3.1, RN-12).
 *
 * <p><b>Como o e-mail sai.</b> O {@link JavaMailSender} do Spring Boot (criado porque existe
 * {@code spring.mail.host}) abre uma conexão SMTP com o servidor configurado, faz o STARTTLS, se
 * identifica e entrega a mensagem. No {@code dev} e nos testes o servidor é o Mailpit: ele aceita tudo e
 * não entrega a ninguém, só guarda e mostra (localhost:8025). Assim nenhum e-mail de teste chega a uma
 * pessoa de verdade, e o teste consegue ler o e-mail pela API HTTP do Mailpit.
 *
 * <p><b>O link</b> é sempre a raiz do front da configuração ({@link MailSettings}) mais um caminho fixo,
 * nunca algo da requisição. O token vai no <b>fragmento</b> ({@code #token=...}), e não na query: o
 * navegador não envia o fragmento a servidor nenhum, então o token não fica no log de acesso do servidor do
 * front, de um proxy ou de uma CDN, nem no header {@code Referer}. O front o lê pelo JavaScript.
 *
 * <p><b>Logs</b>: o assunto, nunca o destinatário (pode ser o e-mail de um terceiro) nem o corpo (leva o
 * token). Quem chama registra o id do Usuário.
 *
 * <p>O envio é síncrono: uma falha do SMTP volta como {@link MailException} para quem chamou decidir
 * (o Convite avisa o Gestor; a redefinição não pode revelar nada). Os tempos máximos do SMTP estão no
 * {@code application.yaml}.
 *
 * <p><b>Observação</b> (plano 006, T3.3): o envio é um span próprio ({@value #OBSERVATION}), filho do span de quem
 * pediu, também quando o pedido roda em segundo plano. O span leva o assunto, nunca o destinatário.
 */
@Component
@EnableConfigurationProperties(MailSettings.class)
public class EmailSender {

    private static final Logger log = LoggerFactory.getLogger(EmailSender.class);

    static final String OBSERVATION = "myparking.mail.send";

    private final JavaMailSender mail;
    private final MailSettings settings;
    private final ObservationRegistry observations;

    public EmailSender(JavaMailSender mail, MailSettings settings, ObservationRegistry observations) {
        if (mail instanceof JavaMailSenderImpl smtp && (smtp.getHost() == null || smtp.getHost().isBlank())) {
            throw new IllegalStateException("MAIL_HOST não definido: sem servidor SMTP, Convites e redefinições"
                    + " de senha não saem");
        }
        this.mail = mail;
        this.settings = settings;
        this.observations = observations;
    }

    /**
     * O link para uma página do front com o token no fragmento: {@code <front-url><path>#token=<token>}.
     *
     * @param path  o caminho da página, fixo no código (por exemplo, {@code /definir-senha})
     * @param token o token aleatório do link
     */
    public URI link(String path, String token) {
        return UriComponentsBuilder.fromUri(settings.frontUrl())
                .path(path)
                .fragment("token=" + token)
                .encode()
                .build()
                .toUri();
    }

    /** Envia um e-mail em texto puro. */
    public void send(String to, String subject, String text) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(settings.from());
        message.setTo(to);
        message.setSubject(subject);
        message.setText(text);
        try {
            Observation.createNotStarted(OBSERVATION, observations)
                    .contextualName("mail send")
                    .lowCardinalityKeyValue("mail.subject", subject)
                    .observe(() -> mail.send(message));
        } catch (MailException e) {
            // Só os tipos dos erros: a mensagem do JavaMail pode trazer o endereço do destinatário.
            log.warn("Falha ao enviar o e-mail \"{}\": {} (causa: {})", subject, e.getClass().getSimpleName(),
                    NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName());
            throw e;
        }
        log.info("E-mail enviado: \"{}\"", subject);
    }
}
