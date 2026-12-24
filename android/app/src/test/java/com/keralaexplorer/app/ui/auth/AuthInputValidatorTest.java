package com.keralaexplorer.app.ui.auth;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.keralaexplorer.app.data.result.AppError;

import org.junit.Test;

import java.util.Arrays;

/** Client checks mirror TECHNICAL_DESIGN §C4.1; server details map to the same problems. */
public class AuthInputValidatorTest {

    private static String repeat(String s, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            b.append(s);
        }
        return b.toString();
    }

    @Test
    public void validRegistration_hasNoProblems() {
        assertTrue(AuthInputValidator.validateRegistration(
                " traveller@example.com ", "a-long-passphrase", " Asha ").isEmpty());
    }

    @Test
    public void registration_requiresEveryField() {
        AuthFormErrors errors = AuthInputValidator.validateRegistration("  ", "", "\t");
        assertEquals(FieldProblem.REQUIRED, errors.getEmail());
        assertEquals(FieldProblem.REQUIRED, errors.getPassword());
        assertEquals(FieldProblem.REQUIRED, errors.getDisplayName());
    }

    @Test
    public void registration_emailRules() {
        assertEquals(FieldProblem.EMAIL_INVALID, email("no-at-sign"));
        assertEquals(FieldProblem.EMAIL_INVALID, email("@example.com"));
        assertEquals(FieldProblem.EMAIL_INVALID, email("a@localhost"));
        assertEquals(FieldProblem.EMAIL_INVALID, email("a b@example.com"));
        assertEquals(FieldProblem.EMAIL_INVALID, email("a@example..com"));
        assertEquals(FieldProblem.EMAIL_TOO_LONG, email(repeat("a", 243) + "@example.com"));
        assertNull(email(repeat("a", 242) + "@example.com"));
    }

    @Test
    public void registration_passwordLengthIsTenToOneHundredTwentyEight() {
        assertEquals(FieldProblem.PASSWORD_TOO_SHORT, password("123456789"));
        assertNull(password("1234567890"));
        assertNull(password(repeat("x", 128)));
        assertEquals(FieldProblem.PASSWORD_TOO_LONG, password(repeat("x", 129)));
        // Code points, not UTF-16 units: ten emoji are ten characters.
        assertNull(password(repeat("\uD83C\uDF34", 10)));
    }

    @Test
    public void registration_passwordMustDifferFromEmail() {
        assertEquals(FieldProblem.PASSWORD_EQUALS_EMAIL, AuthInputValidator.validateRegistration(
                "Traveller@Example.com", "traveller@example.com", "Asha").getPassword());
    }

    @Test
    public void registration_displayNameRules() {
        assertNull(name(repeat("a", 60)));
        assertEquals(FieldProblem.DISPLAY_NAME_TOO_LONG, name(repeat("a", 61)));
        assertEquals(FieldProblem.DISPLAY_NAME_INVALID_CHARACTERS, name("As\u0007ha"));
    }

    @Test
    public void login_onlyRequiresBothFields() {
        assertTrue(AuthInputValidator.validateLogin("anything", "x").isEmpty());
        AuthFormErrors errors = AuthInputValidator.validateLogin(" ", "");
        assertEquals(FieldProblem.REQUIRED, errors.getEmail());
        assertEquals(FieldProblem.REQUIRED, errors.getPassword());
        assertEquals(FieldProblem.PASSWORD_TOO_LONG,
                AuthInputValidator.validateLogin("a@example.com", repeat("x", 129)).getPassword());
    }

    @Test
    public void normalisation_trimsUnicodeWhitespace() {
        assertEquals("a@example.com", AuthInputValidator.normaliseEmail("\u2003 a@example.com \n"));
        assertEquals("Asha", AuthInputValidator.normaliseDisplayName("  Asha\t"));
    }

    @Test
    public void serverDetails_mapToFieldProblems() {
        AuthFormErrors errors = AuthFormErrors.fromServer(Arrays.asList(
                new AppError.FieldError("email", "INVALID_EMAIL"),
                new AppError.FieldError(null, "PASSWORD_EQUALS_EMAIL"),
                new AppError.FieldError("display_name", "CONTROL_CHARACTERS")));
        assertEquals(FieldProblem.EMAIL_INVALID, errors.getEmail());
        assertEquals(FieldProblem.PASSWORD_EQUALS_EMAIL, errors.getPassword());
        assertEquals(FieldProblem.DISPLAY_NAME_INVALID_CHARACTERS, errors.getDisplayName());
        assertTrue(!errors.hasOther());

        AuthFormErrors lengths = AuthFormErrors.fromServer(Arrays.asList(
                new AppError.FieldError("password", "STRING_TOO_SHORT"),
                new AppError.FieldError("display_name", "STRING_TOO_LONG"),
                new AppError.FieldError("email", "STRING_TOO_LONG"),
                new AppError.FieldError("unknown_field", "EXTRA_FORBIDDEN")));
        assertEquals(FieldProblem.PASSWORD_TOO_SHORT, lengths.getPassword());
        assertEquals(FieldProblem.DISPLAY_NAME_TOO_LONG, lengths.getDisplayName());
        assertEquals(FieldProblem.EMAIL_TOO_LONG, lengths.getEmail());
        assertTrue(lengths.hasOther());
    }

    @Test
    public void failedState_showsServerFieldProblems() {
        AuthFormState state = AuthFormState.failed(AppError.validation(422, Arrays.asList(
                new AppError.FieldError("password", "STRING_TOO_LONG"))));
        assertEquals(FieldProblem.PASSWORD_TOO_LONG, state.getFieldErrors().getPassword());
        assertEquals(AuthFormState.Status.EDITING, state.getStatus());
    }

    private static FieldProblem email(String value) {
        return AuthInputValidator.validateRegistration(value, "a-long-passphrase", "Asha").getEmail();
    }

    private static FieldProblem password(String value) {
        return AuthInputValidator.validateRegistration("a@example.com", value, "Asha").getPassword();
    }

    private static FieldProblem name(String value) {
        return AuthInputValidator.validateRegistration("a@example.com", "a-long-passphrase", value)
                .getDisplayName();
    }
}
