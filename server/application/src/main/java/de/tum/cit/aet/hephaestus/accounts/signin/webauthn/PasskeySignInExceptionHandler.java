package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import com.webauthn4j.converter.exception.DataConversionException;
import com.webauthn4j.verifier.exception.VerificationException;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.core.JacksonException;

@RestControllerAdvice(assignableTypes = PasskeySignInController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PasskeySignInExceptionHandler {
    private final AuthEventLogger audit;

    @ExceptionHandler({
        PasskeyRequiredException.class,
        DataConversionException.class,
        VerificationException.class,
        JacksonException.class,
        HttpMessageNotReadableException.class,
        MethodArgumentNotValidException.class,
        IllegalArgumentException.class
    })
    public ProblemDetail refused() {
        audit.event(AuthEvent.EventType.LOGIN_FAILED, AuthEvent.Result.FAILURE)
                .failureReason("passkey_sign_in_refused")
                .record();
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.UNAUTHORIZED, "Couldn’t sign in with a passkey. Try again or use a connected account.");
    }
}
