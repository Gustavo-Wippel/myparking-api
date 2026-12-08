package com.myparking.api.tenancy.crypto;

import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Teste unitário puro: sem Spring e sem banco. Roda em milissegundos.
 * Cada teste usa uma chave aleatória gerada em memória; nenhuma chave real é usada.
 */
class CredentialCipherTest {

    private static final String SLUG = "demo-a";
    private static final String PASSWORD = "s3nh@-F0rte!";

    private final CredentialCipher cipher = new CredentialCipher(randomKey(32));

    @Test
    void decryptReturnsTheOriginalPassword() {
        byte[] encrypted = cipher.encrypt(PASSWORD, SLUG);

        assertThat(cipher.decrypt(encrypted, SLUG)).isEqualTo(PASSWORD);
    }

    @Test
    void sameInputEncryptedTwiceGivesDifferentBytes() {
        // Nonce aleatório: quem lê a tabela não descobre que duas Empresas têm a mesma senha.
        byte[] first = cipher.encrypt(PASSWORD, SLUG);
        byte[] second = cipher.encrypt(PASSWORD, SLUG);

        assertThat(first).isNotEqualTo(second);
        assertThat(cipher.decrypt(second, SLUG)).isEqualTo(PASSWORD);
    }

    @Test
    void storedFormatIsVersionNonceCiphertextAndTag() {
        byte[] encrypted = cipher.encrypt(PASSWORD, SLUG);

        assertThat(encrypted[0]).isEqualTo(CredentialCipher.FORMAT_VERSION);
        // 1 (versão) + 12 (nonce) + tamanho da senha + 16 (tag): o GCM não muda o tamanho do texto.
        assertThat(encrypted).hasSize(1 + 12 + PASSWORD.getBytes().length + 16);
    }

    @Test
    void tamperedCiphertextIsRejected() {
        byte[] encrypted = cipher.encrypt(PASSWORD, SLUG);
        encrypted[encrypted.length - 20] ^= 0x01; // inverte um único bit da senha cifrada

        assertThatThrownBy(() -> cipher.decrypt(encrypted, SLUG))
                .isInstanceOf(CredentialCipherException.class)
                .hasMessageContaining("dado alterado");
    }

    @Test
    void passwordOfAnotherTenantIsRejected() {
        // Simula a senha cifrada da demo-a copiada para a linha da demo-b (dado associado = slug).
        byte[] encryptedForA = cipher.encrypt(PASSWORD, "demo-a");

        assertThatThrownBy(() -> cipher.decrypt(encryptedForA, "demo-b"))
                .isInstanceOf(CredentialCipherException.class);
    }

    @Test
    void anotherKeyCannotDecrypt() {
        byte[] encrypted = cipher.encrypt(PASSWORD, SLUG);
        CredentialCipher otherKey = new CredentialCipher(randomKey(32));

        assertThatThrownBy(() -> otherKey.decrypt(encrypted, SLUG))
                .isInstanceOf(CredentialCipherException.class);
    }

    @Test
    void unknownVersionIsRejected() {
        byte[] encrypted = cipher.encrypt(PASSWORD, SLUG);
        encrypted[0] = 9;

        assertThatThrownBy(() -> cipher.decrypt(encrypted, SLUG))
                .isInstanceOf(CredentialCipherException.class)
                .hasMessageContaining("Versão");
    }

    @Test
    void missingOrTruncatedInputIsRejected() {
        assertThatThrownBy(() -> cipher.decrypt(null, SLUG)).isInstanceOf(CredentialCipherException.class);
        assertThatThrownBy(() -> cipher.decrypt(new byte[10], SLUG)).isInstanceOf(CredentialCipherException.class);
    }

    @Test
    void apiDoesNotStartWithMissingOrInvalidKey() {
        assertThatThrownBy(() -> new CredentialCipher(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new CredentialCipher("  ")).isInstanceOf(IllegalStateException.class);
        // Placeholder sem valor: é o que o Spring entrega quando a variável de ambiente não existe.
        assertThatThrownBy(() -> new CredentialCipher("${TENANT_CREDENTIALS_KEY}"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Base64");
        // AES-128 (16 bytes): tamanho errado para o AES-256 que decidimos.
        String shortKey = randomKey(16);
        assertThatThrownBy(() -> new CredentialCipher(shortKey))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes")
                .hasMessageNotContaining(shortKey); // a mensagem nunca expõe a chave
    }

    private static String randomKey(int bytes) {
        byte[] key = new byte[bytes];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }
}
