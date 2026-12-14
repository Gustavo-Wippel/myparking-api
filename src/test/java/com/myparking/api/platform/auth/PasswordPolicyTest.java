package com.myparking.api.platform.auth;

import com.myparking.api.shared.error.GlobalExceptionHandler;
import com.myparking.api.shared.error.GlobalExceptionHandler.FieldViolation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** As regras de senha da RN-13 (T1.2, ADR 0016). */
class PasswordPolicyTest {

    private static final PasswordPolicy policy = new PasswordPolicy();
    private static final String EMAIL = "gestora.centro@empresa.com.br";

    @Test
    void aStrongPasswordPasses() {
        assertThat(policy.problems("Cavalo Bateria 7 Grampo!", EMAIL)).isEmpty();
    }

    @Test
    void fifteenAndSixtyFourCharactersAreTheLimits() {
        String fifteen = "Aa1!" + "x".repeat(11);
        String sixtyFour = "Aa1!" + "x".repeat(60);

        assertThat(policy.problems(fifteen, EMAIL)).isEmpty();
        assertThat(policy.problems(sixtyFour, EMAIL)).isEmpty();
        assertThat(policy.problems(fifteen.substring(1), EMAIL)).contains(PasswordPolicy.LENGTH);
        assertThat(policy.problems(sixtyFour + "x", EMAIL)).containsExactly(PasswordPolicy.LENGTH);
    }

    @Test
    void anEmojiCountsAsOneCharacter() {
        // 14 caracteres + 1 emoji = 15 caracteres, mas 16 "char" do Java.
        String withEmoji = "Aa1!" + "x".repeat(10) + "🚗";
        assertThat(withEmoji).hasSize(16);

        assertThat(policy.problems(withEmoji, EMAIL)).isEmpty();
        assertThat(policy.problems(withEmoji.substring(1), EMAIL)).contains(PasswordPolicy.LENGTH);
    }

    @Test
    void anUnnormalizedAccentDoesNotInflateTheLength() {
        // "É" como "E" + acento combinado: 2 code points antes do NFC, 1 depois.
        String fourteenAfterNfc = "É" + "a1!" + "x".repeat(10);

        assertThat(policy.problems(fourteenAfterNfc, EMAIL)).containsExactly(PasswordPolicy.LENGTH);
    }

    @Test
    void eachMissingCharacterTypeIsReported() {
        assertThat(policy.problems("cavalo bateria 7 grampo!", EMAIL)).containsExactly(PasswordPolicy.UPPERCASE);
        assertThat(policy.problems("Cavalo Bateria sete Grampo!", EMAIL)).containsExactly(PasswordPolicy.DIGIT);
        assertThat(policy.problems("Cavalo Bateria 7 Grampo", EMAIL)).containsExactly(PasswordPolicy.SPECIAL);
    }

    @Test
    void accentedLettersAndSpacesAreAccepted() {
        assertThat(policy.problems("Ética é ação 2026, não só regra.", EMAIL)).isEmpty();
        assertThat(policy.problems("ética em ação 2026 não só regra.", EMAIL))
                .as("'É' conta como maiúscula; sem ela, falta a maiúscula")
                .containsExactly(PasswordPolicy.UPPERCASE);
    }

    @Test
    void aSpaceIsNotASpecialCharacter() {
        assertThat(policy.problems("Cavalo Bateria 7 Grampo", EMAIL)).containsExactly(PasswordPolicy.SPECIAL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1q2w3e4r5t6y7u8i9o0p", "123456789987654321"})
    void aPasswordFromTheCommonListIsRefused(String common) {
        assertThat(policy.problems(common, EMAIL)).contains(PasswordPolicy.COMMON);
    }

    @Test
    void theCommonListIgnoresCaseButComparesTheWholePassword() {
        assertThat(policy.problems("1Q2W3E4R5T6Y7U8I9O0P", EMAIL)).contains(PasswordPolicy.COMMON);
        assertThat(policy.problems("1q2w3e4r5t6y7u8i9o0p-Extra!", EMAIL)).doesNotContain(PasswordPolicy.COMMON);
    }

    @Test
    void theUsersOwnEmailIsRefused() {
        assertThat(policy.problems("Gestora.Centro@Empresa.com.br", EMAIL)).contains(PasswordPolicy.COMMON);
    }

    @Test
    void allProblemsComeBackAtOnceAndNeverIncludeThePassword() {
        String password = "abc";

        assertThatThrownBy(() -> policy.check("newPassword", password, EMAIL))
                .isInstanceOfSatisfying(WeakPasswordException.class, ex -> {
                    assertThat(ex.getStatusCode().value()).isEqualTo(400);
                    assertThat(ex.getCode()).isEqualTo("VALIDATION_ERROR");
                    @SuppressWarnings("unchecked")
                    List<FieldViolation> errors = (List<FieldViolation>) ex.getBody().getProperties()
                            .get(GlobalExceptionHandler.ERRORS);
                    assertThat(errors).extracting(FieldViolation::field).containsOnly("newPassword");
                    assertThat(errors).extracting(FieldViolation::message).containsExactly(
                            PasswordPolicy.LENGTH, PasswordPolicy.UPPERCASE, PasswordPolicy.DIGIT,
                            PasswordPolicy.SPECIAL);
                    assertThat(ex.getMessage()).doesNotContain(password);
                });
    }

    @Test
    void aMissingPasswordIsReportedNotThrownAsNullPointer() {
        assertThat(policy.problems(null, EMAIL)).contains(PasswordPolicy.LENGTH);
    }
}
