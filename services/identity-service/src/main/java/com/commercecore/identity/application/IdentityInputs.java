package com.commercecore.identity.application;

import java.util.Locale;

import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Component;

@Component
public class IdentityInputs {
    private record EmailSyntax(@NotBlank @Email @Size(max = 254) String value) { }
    private final Validator validator;

    public IdentityInputs(Validator validator) {
        this.validator = validator;
    }

    public String email(String email) {
        String normalized = email == null ? null : email.trim().toLowerCase(Locale.ROOT);
        if (!validator.validate(new EmailSyntax(normalized)).isEmpty()) {
            throw new InvalidIdentityInputException("A syntactically valid email of at most 254 characters is required");
        }
        return normalized;
    }

    public void registrationPassword(String password) {
        loginPassword(password);
        if (password.codePointCount(0, password.length()) < 12) {
            throw new InvalidIdentityInputException("Password must contain 12 to 128 Unicode characters");
        }
    }

    public void loginPassword(String password) {
        if (password == null || password.codePointCount(0, password.length()) > 128
                || password.codePoints().anyMatch(character -> character >= 0xD800 && character <= 0xDFFF)) {
            throw new InvalidIdentityInputException("Password must be well-formed Unicode of at most 128 characters");
        }
    }
}
