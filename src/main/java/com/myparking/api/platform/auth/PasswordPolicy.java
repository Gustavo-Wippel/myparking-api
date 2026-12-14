package com.myparking.api.platform.auth;

import com.myparking.api.shared.security.PasswordConfig;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * As regras de senha (RN-13, ADR 0016).
 *
 * <ul>
 *   <li><b>15 a 64 caracteres</b> (NIST SP 800-63B-4), contados por <i>code point</i>: um emoji é um
 *       caractere, embora o Java o guarde em dois {@code char}. Antes de contar, a senha é normalizada
 *       (NFC), como no hash.</li>
 *   <li><b>Uma maiúscula, um número e um caractere especial</b>: o desvio consciente do NIST, escolhido
 *       pelo Gustavo. Acentos contam ("É" é maiúscula); espaço é aceito, mas não conta como especial.</li>
 *   <li><b>Fora da lista de senhas comuns</b> ({@code security/common-passwords.txt}, carregada uma vez)
 *       e diferente do e-mail do próprio Usuário (uma "palavra do contexto" do NIST; o nome do serviço
 *       sozinho já cai no mínimo de 15 caracteres). A
 *       comparação é com a senha <b>inteira</b>, sem diferenciar maiúsculas, como o NIST pede.</li>
 * </ul>
 *
 * <p>Todos os problemas voltam de uma vez. Nenhuma mensagem e nenhum log incluem a senha.
 */
@Component
public class PasswordPolicy {

    static final int MIN_LENGTH = 15;
    static final int MAX_LENGTH = 64;
    static final String COMMON_PASSWORDS = "security/common-passwords.txt";

    static final String LENGTH = "A senha precisa ter de " + MIN_LENGTH + " a " + MAX_LENGTH + " caracteres.";
    static final String UPPERCASE = "A senha precisa ter pelo menos uma letra maiúscula.";
    static final String DIGIT = "A senha precisa ter pelo menos um número.";
    static final String SPECIAL = "A senha precisa ter pelo menos um caractere especial, como ! @ # $ %.";
    static final String COMMON = "Essa senha é fácil de adivinhar. Escolha outra.";

    private final Set<String> commonPasswords;

    public PasswordPolicy() {
        this.commonPasswords = load();
    }

    /**
     * Confere a senha e lança {@link WeakPasswordException} com todos os problemas encontrados.
     *
     * @param field    o nome do campo na requisição ({@code password}, {@code newPassword})
     * @param password a senha como chegou
     * @param email    o e-mail do Usuário, para a regra das palavras do contexto
     */
    public void check(String field, String password, String email) {
        List<String> problems = problems(password, email);
        if (!problems.isEmpty()) {
            throw new WeakPasswordException(field, problems);
        }
    }

    /** As regras quebradas, na ordem em que o front deve mostrá-las; vazia se a senha serve. */
    public List<String> problems(String password, String email) {
        String normalized = PasswordConfig.normalize(password == null ? "" : password);
        List<String> problems = new ArrayList<>();
        int length = normalized.codePointCount(0, normalized.length());
        if (length < MIN_LENGTH || length > MAX_LENGTH) {
            problems.add(LENGTH);
        }
        if (normalized.codePoints().noneMatch(Character::isUpperCase)) {
            problems.add(UPPERCASE);
        }
        if (normalized.codePoints().noneMatch(Character::isDigit)) {
            problems.add(DIGIT);
        }
        if (normalized.codePoints().noneMatch(PasswordPolicy::isSpecial)) {
            problems.add(SPECIAL);
        }
        if (isGuessable(normalized, email)) {
            problems.add(COMMON);
        }
        return problems;
    }

    private static boolean isSpecial(int codePoint) {
        return !Character.isLetterOrDigit(codePoint) && !Character.isWhitespace(codePoint)
                && !Character.isISOControl(codePoint);
    }

    private boolean isGuessable(String password, String email) {
        String lower = password.toLowerCase(Locale.ROOT);
        if (commonPasswords.contains(lower)) {
            return true;
        }
        if (email == null || email.isBlank()) {
            return false;
        }
        String lowerEmail = email.trim().toLowerCase(Locale.ROOT);
        int at = lowerEmail.indexOf('@');
        return lower.equals(lowerEmail) || (at > 0 && lower.equals(lowerEmail.substring(0, at)));
    }

    private static Set<String> load() {
        Set<String> passwords = new HashSet<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new ClassPathResource(COMMON_PASSWORDS).getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isEmpty() && !line.startsWith("#")) {
                    passwords.add(line.toLowerCase(Locale.ROOT));
                }
            }
        } catch (IOException e) {
            // Sem a lista, a regra não funcionaria: melhor não subir do que aceitar senhas comuns.
            throw new UncheckedIOException("Lista de senhas comuns não encontrada: " + COMMON_PASSWORDS, e);
        }
        return Set.copyOf(passwords);
    }
}
