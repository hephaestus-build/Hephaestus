package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeRunnerProfile;
import de.tum.cit.aet.hephaestus.agentruns.runtime.PiRunnerProfile;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.ResourceLimits;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxSpec;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmProbeTarget;
import de.tum.cit.aet.hephaestus.connections.connection.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceConnectionTokenRequestDTO;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateProperties;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.connections.integrations.github.webhook.GitHubWebhookProperties;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.ReconnectGitLabRequestDTO;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackOAuthClient.OAuthV2Access;
import de.tum.cit.aet.hephaestus.platform.security.SecurityProperties;
import java.lang.reflect.RecordComponent;
import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpHeaders;

/**
 * A request, an answer or a setting can reach a log line or an exception as text. That text of a record of the server
 * leaves out each part that this test knows as a secret.
 */
class RecordSecretsTest extends HephaestusArchitectureTest {
    /** Long enough for a record that demands a length. The name of the part follows, so that no two secrets are equal. */
    private static final String SECRET = "sentinel-secret-with-32-characters-";

    private static final Pattern SECRET_NAME = Pattern.compile(
            ".*(token|secret|password|apiKey|privateKey|signingKey|encryptionKey|cookieKey|codeVerifier|authorization)"
                    + "(previous)?",
            Pattern.CASE_INSENSITIVE);

    /** In Connections these names mean a secret. Elsewhere they also name an error or a practice. */
    private static final Set<String> SECRET_NAMES_OF_CONNECTIONS = Set.of("code", "key");

    /**
     * Secrets whose name also names something that is no secret elsewhere, such as the code of an error, and parts that
     * contain a secret, such as the address with a code or the environment of a sandbox.
     */
    private static final Set<String> NAMED_OTHERWISE = Set.of(
            "ClientSessionController$ClientTokenRequestDTO.code",
            "ConnectionStrategy$ConnectInitiation$RedirectToVendor.vendorUrl",
            "CookieOAuth2AuthorizationRequestRepository$StoredAuthorizationRequest.additionalParameters",
            "CookieOAuth2AuthorizationRequestRepository$StoredAuthorizationRequest.attributes",
            "CookieOAuth2AuthorizationRequestRepository$StoredAuthorizationRequest.authorizationRequestUri",
            "CookieOAuth2AuthorizationRequestRepository$StoredAuthorizationRequest.state",
            "HephaestusJwtIssuer$Token.value",
            "LlmProxyService$Exchange.headers",
            "McpAuthorizationService$Approval$Approved.location",
            "McpAuthorizationService$TokenRequest.code",
            "McpConsentRedirectDTO.redirectUri",
            "PasskeyController$RecoverPasskeyRequestDTO.code",
            "PasskeyController$RegisterPasskeyRequestDTO.credentialJson",
            "PasskeyController$VerifyPasskeyRequestDTO.credentialJson",
            "PasskeyService$PasskeyRecoveryCodesDTO.codes",
            "PiRuntimeFactory$PiPlan.environment",
            "PracticeSandboxSpec.environment",
            "SandboxClaims$Claim.env",
            "SandboxSpec.environment",
            "SignedState.value",
            "TokenRenewal$Token.value");

    static Stream<Class<?>> recordsWithASecret() {
        return classes.stream()
                .filter(JavaClass::isRecord)
                .<Class<?>>map(JavaClass::reflect)
                .filter(type -> Arrays.stream(type.getRecordComponents()).anyMatch(RecordSecretsTest::isSecret));
    }

    @ParameterizedTest
    @MethodSource("recordsWithASecret")
    void shouldPrintNoSecret(Class<?> type) throws ReflectiveOperationException {
        var components = List.of(type.getRecordComponents());
        var constructor = type.getDeclaredConstructor(
                components.stream().map(RecordComponent::getType).toArray(Class<?>[]::new));
        constructor.setAccessible(true);

        var printed = constructor
                .newInstance(components.stream().map(RecordSecretsTest::value).toArray())
                .toString();

        assertThat(printed).startsWith(type.getSimpleName()).doesNotContain(SECRET);
    }

    @Test
    void shouldFindTheRequestsTheAnswersAndTheSettingsThatHoldASecret() {
        assertThat(recordsWithASecret())
                .contains(
                        CreateWorkspaceRequestDTO.class,
                        ReplaceConnectionTokenRequestDTO.class,
                        ReconnectGitLabRequestDTO.class,
                        OAuthV2Access.class,
                        OAuthStateProperties.class,
                        GitHubWebhookProperties.class,
                        WebhookRoutingProperties.class,
                        AuthProperties.class,
                        SecurityProperties.class,
                        LlmProbeTarget.class,
                        SandboxSpec.class);
        assertThat(recordsWithASecret()
                        .flatMap(type -> Arrays.stream(type.getRecordComponents()))
                        .map(RecordSecretsTest::nameInRecord))
                .containsAll(NAMED_OTHERWISE);
    }

    /** GitLab sends the secret of a webhook in a header, and its address holds the ID of the route. */
    @Test
    void shouldPrintOnlyTheNamesOfTheHeadersOfAWebhook() {
        var headers = Map.of("X-Gitlab-Token", SECRET);

        assertThat(new WebhookRequest("/" + SECRET, "key=" + SECRET, new byte[0], headers).toString())
                .contains("X-Gitlab-Token")
                .doesNotContain(SECRET);
    }

    private static boolean isSecret(RecordComponent component) {
        String name = component.getName();
        if (NAMED_OTHERWISE.contains(nameInRecord(component))) return true;
        if (component.getType() != String.class) return false;
        return SECRET_NAME.matcher(name).matches()
                || (component.getDeclaringRecord().getPackageName().startsWith(BASE_PACKAGE + ".connections")
                        && SECRET_NAMES_OF_CONNECTIONS.contains(name));
    }

    /** Names the enclosing types too, because two records can have the same simple name. */
    private static String nameInRecord(RecordComponent component) {
        Class<?> type = component.getDeclaringRecord();
        return type.getName().substring(type.getPackageName().length() + 1) + "." + component.getName();
    }

    /** A value that the record's constructor accepts. */
    private static @Nullable Object value(RecordComponent component) {
        Class<?> type = component.getType();
        String text = isSecret(component) ? SECRET + component.getName() : "example";
        if (type == String.class) return text;
        if (type == List.class) return isSecret(component) ? List.of(text) : List.of();
        if (type == Map.class) return isSecret(component) ? Map.of("NAME", text) : Map.of();
        if (type == HttpHeaders.class) return headers(text);
        if (type == boolean.class) return false;
        if (type == int.class) return 100;
        if (type == Integer.class) return 2;
        if (type == long.class) return 1L;
        if (type == UUID.class) return new UUID(0, 1);
        if (type == URI.class) return URI.create("http://localhost" + (isSecret(component) ? "/" + text : ""));
        if (type == ResourceLimits.class) return new ResourceLimits(1, Duration.ofMinutes(1));
        if (type == PiRunnerProfile.class) return new PracticeRunnerProfile();
        return null;
    }

    private static HttpHeaders headers(String value) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(value);
        return headers;
    }
}
