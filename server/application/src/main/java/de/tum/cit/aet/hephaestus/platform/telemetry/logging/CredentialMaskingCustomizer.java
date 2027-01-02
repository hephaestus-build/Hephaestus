package de.tum.cit.aet.hephaestus.platform.telemetry.logging;

import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;

/**
 * Masks credential-shaped values in every structured log line, as {@code logging.structured.json.customizer}.
 *
 * <p>This is a last line of defence for the forms of {@link CredentialForm}, not redaction. A name, an email address, a
 * prompt or a provider body passes through unchanged; the call site must not log it.
 */
public class CredentialMaskingCustomizer implements StructuredLoggingJsonMembersCustomizer<Object> {

    private static final String MASK = "***";

    private static final Set<String> SECRET_FIELDS = Set.of(
            "password",
            "secret",
            "token",
            "access_token",
            "accessToken",
            "refresh_token",
            "refreshToken",
            "authorization",
            "Authorization",
            "api_key",
            "apiKey",
            "client_secret",
            "clientSecret",
            "cookie",
            "Cookie",
            "set-cookie",
            "Set-Cookie",
            "x-api-key",
            "X-Api-Key",
            "private-token",
            "PRIVATE-TOKEN",
            "Private-Token",
            "x-gitlab-token",
            "X-Gitlab-Token",
            "privateKey",
            "private_key");

    @Override
    public void customize(JsonWriter.Members<Object> members) {
        JsonWriter.ValueProcessor<Object> masking = CredentialMaskingCustomizer::mask;
        members.applyingValueProcessor(masking);
    }

    private static @Nullable Object mask(JsonWriter.MemberPath path, @Nullable Object value) {
        if (value == null) return null;
        String name = path.name();
        if (name != null && SECRET_FIELDS.contains(name)) return MASK;
        if (!(value instanceof CharSequence text)) return value;
        return CredentialForm.mask(text.toString());
    }
}
