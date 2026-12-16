package com.myparking.api.shared.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import javax.crypto.SecretKey;
import java.util.List;

/**
 * Quem assina e quem confere os tokens (ADR 0011). As duas peças são do Spring Security (com a
 * biblioteca Nimbus por baixo): nenhuma criptografia é escrita à mão.
 *
 * <p><b>Só HS256.</b> O decoder do Spring, montado com chave secreta, aceita apenas o algoritmo
 * configurado: um token com {@code "alg":"none"} ou {@code "alg":"RS256"} é recusado antes de qualquer
 * conta (RFC 8725, 3.1: a biblioteca não pode deixar o próprio token escolher o algoritmo).
 *
 * <p><b>O que se confere</b>, em ordem: a assinatura; {@code exp} e {@code nbf} (com a tolerância padrão
 * de 60 s do Spring para relógios diferentes); {@code iss}; {@code aud} (o Spring não confere por padrão;
 * aqui confere); e, por último, se a Sessão do {@code sid} ainda vale ({@link ActiveSessionValidator}).
 */
@Configuration
@EnableConfigurationProperties(JwtProperties.class)
class JwtConfig {

    @Bean
    JwtEncoder jwtEncoder(JwtProperties properties) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(properties.secretKey()));
    }

    @Bean
    JwtDecoder jwtDecoder(JwtProperties properties, SessionChecker sessions) {
        SecretKey key = properties.secretKey();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(validator(properties, sessions));
        return decoder;
    }

    static OAuth2TokenValidator<Jwt> validator(JwtProperties properties, SessionChecker sessions) {
        OAuth2TokenValidator<Jwt> audience = new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
                aud -> aud != null && aud.contains(properties.audience()));
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(properties.issuer()), audience,
                new ActiveSessionValidator(sessions));
    }
}
