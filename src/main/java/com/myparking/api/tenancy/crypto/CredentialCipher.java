package com.myparking.api.tenancy.crypto;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Criptografa e descriptografa as senhas dos bancos das Empresas com AES-256-GCM (ADR 0004).
 *
 * <p>Formato gravado em {@code tenant.db_password_encrypted}:
 * <pre>
 * [versão: 1 byte][nonce: 12 bytes][senha cifrada: N bytes][tag: 16 bytes]
 * </pre>
 * <ul>
 *   <li><b>versão</b>: qual chave/formato cifrou o valor. Prepara a rotação de chave (ciclo
 *       futuro) sem precisar adivinhar a chave de cada linha;</li>
 *   <li><b>nonce</b>: aleatório e novo a cada criptografia. No GCM, repetir um nonce com a mesma
 *       chave permite recuperar dados e forjar mensagens;</li>
 *   <li><b>tag</b>: a "assinatura" do GCM. Qualquer bit alterado faz a descriptografia falhar.</li>
 * </ul>
 *
 * <p><b>Dado associado (AAD)</b>: o slug da Empresa entra no cálculo da tag sem ser cifrado. Uma
 * senha cifrada copiada para a linha de outra Empresa não descriptografa (RN-08). O slug é
 * imutável (RN-12), então nunca deixa de bater.
 *
 * <p>Thread-safe: um {@link Cipher} novo por operação (ele guarda estado e não pode ser
 * compartilhado); {@link SecureRandom} e {@link SecretKey} podem.
 */
@Component
public class CredentialCipher {

    static final byte FORMAT_VERSION = 1;
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int KEY_LENGTH_BYTES = 32;   // AES-256
    private static final int NONCE_LENGTH_BYTES = 12; // tamanho recomendado para o GCM (NIST SP 800-38D)
    private static final int TAG_LENGTH_BITS = 128;   // tag de 16 bytes, o máximo do GCM
    private static final int MIN_LENGTH = 1 + NONCE_LENGTH_BYTES + TAG_LENGTH_BITS / 8;
    /** Prefixo do AAD: separa este uso da chave de qualquer outro que venha a existir. */
    private static final String AAD_PREFIX = "tenant-db-password:";

    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    public CredentialCipher(@Value("${myparking.crypto.tenant-credentials-key}") String base64Key) {
        this.key = parseKey(base64Key);
    }

    /** Criptografa a senha do banco da Empresa {@code tenantSlug}. Cada chamada gera bytes diferentes. */
    public byte[] encrypt(String password, String tenantSlug) {
        byte[] nonce = new byte[NONCE_LENGTH_BYTES];
        random.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, nonce));
            cipher.updateAAD(aad(tenantSlug));
            byte[] ciphertextAndTag = cipher.doFinal(password.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(1 + nonce.length + ciphertextAndTag.length)
                    .put(FORMAT_VERSION)
                    .put(nonce)
                    .put(ciphertextAndTag)
                    .array();
        } catch (GeneralSecurityException e) {
            throw new CredentialCipherException("Falha ao criptografar a senha do banco da Empresa", e);
        }
    }

    /**
     * Descriptografa a senha do banco da Empresa {@code tenantSlug}.
     *
     * @throws CredentialCipherException se os bytes foram alterados, se pertencem a outra Empresa,
     *         se foram cifrados com outra chave ou se a versão é desconhecida
     */
    public String decrypt(byte[] encrypted, String tenantSlug) {
        if (encrypted == null || encrypted.length < MIN_LENGTH) {
            throw new CredentialCipherException("Senha criptografada ausente ou curta demais", null);
        }
        ByteBuffer buffer = ByteBuffer.wrap(encrypted);
        byte version = buffer.get();
        if (version != FORMAT_VERSION) {
            throw new CredentialCipherException("Versão de criptografia desconhecida: " + version, null);
        }
        byte[] nonce = new byte[NONCE_LENGTH_BYTES];
        buffer.get(nonce);
        byte[] ciphertextAndTag = new byte[buffer.remaining()];
        buffer.get(ciphertextAndTag);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, nonce));
            cipher.updateAAD(aad(tenantSlug));
            return new String(cipher.doFinal(ciphertextAndTag), StandardCharsets.UTF_8);
        } catch (AEADBadTagException e) {
            // A tag não confere: dado adulterado, chave errada ou senha de outra Empresa.
            throw new CredentialCipherException(
                    "Senha criptografada inválida para a Empresa '" + tenantSlug
                            + "' (dado alterado, chave errada ou senha de outra Empresa)", e);
        } catch (GeneralSecurityException e) {
            throw new CredentialCipherException("Falha ao descriptografar a senha do banco da Empresa", e);
        }
    }

    private static byte[] aad(String tenantSlug) {
        return (AAD_PREFIX + tenantSlug).getBytes(StandardCharsets.UTF_8);
    }

    /** Fail fast: valida a chave na criação do bean; as mensagens nunca incluem o valor da chave. */
    private static SecretKey parseKey(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            throw new IllegalStateException("TENANT_CREDENTIALS_KEY não definida. Gere com: openssl rand -base64 32");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("TENANT_CREDENTIALS_KEY não é um Base64 válido. Gere com: openssl rand -base64 32");
        }
        if (bytes.length != KEY_LENGTH_BYTES) {
            throw new IllegalStateException("TENANT_CREDENTIALS_KEY deve ter " + KEY_LENGTH_BYTES
                    + " bytes (AES-256), mas tem " + bytes.length + ". Gere com: openssl rand -base64 32");
        }
        return new SecretKeySpec(bytes, "AES");
    }
}
