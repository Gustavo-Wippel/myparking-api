package com.myparking.api.shared.security;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Emite o JWT de uma Sessão (ADR 0011).
 *
 * <p><b>Anatomia.</b> Um JWT são três partes em Base64URL separadas por ponto:
 * {@code cabeçalho.claims.assinatura}. O cabeçalho diz o algoritmo ({@code {"alg":"HS256"}}); as
 * claims são o conteúdo; a assinatura é o HMAC-SHA256 das duas primeiras com a chave secreta. Assinado
 * <b>não</b> é cifrado: qualquer um lê as claims (no jwt.io, por exemplo). Por isso o token não leva
 * e-mail, nome nem nada sensível: só ids e o Perfil. A assinatura garante que ninguém as alterou.
 *
 * <p><b>Claims.</b> {@code iss} (quem emitiu), {@code aud} (para quem), {@code sub} (o id do Usuário),
 * {@code sid} (o id da Sessão), {@code role} (o Perfil, ou {@code PLATFORM_ADMIN}), {@code tenant} (o
 * slug da Empresa; ausente na Sessão "Plataforma"), {@code iat} e {@code exp} (igual ao vencimento da
 * Sessão).
 */
@Component
public class JwtIssuer {

    public static final String SESSION_ID = "sid";
    public static final String ROLE = "role";
    public static final String TENANT = "tenant";

    private final JwtEncoder encoder;
    private final JwtProperties properties;

    public JwtIssuer(JwtEncoder encoder, JwtProperties properties) {
        this.encoder = encoder;
        this.properties = properties;
    }

    /**
     * @param tenantSlug a Empresa da Sessão, ou {@code null} na Sessão "Plataforma"
     */
    public String issue(UUID userId, UUID sessionId, String role, String tenantSlug,
                        Instant issuedAt, Instant expiresAt) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(properties.issuer())
                .audience(List.of(properties.audience()))
                .subject(userId.toString())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim(SESSION_ID, sessionId.toString())
                .claim(ROLE, role);
        if (tenantSlug != null) {
            claims.claim(TENANT, tenantSlug);
        }
        // Sem o cabeçalho explícito, o NimbusJwtEncoder tentaria RS256 (o padrão) e falharia com a chave HMAC.
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }
}
