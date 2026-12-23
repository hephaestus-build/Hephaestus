package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceConnectionTokenRequestDTO;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateProperties;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubWebhookProperties;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.ReconnectGitLabRequestDTO;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackOAuthClient.OAuthV2Access;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * A request, an answer or a setting can reach a log line or an exception as text. A record of Connections, or of the
 * creation of a workspace, contains none of its secrets in that text.
 */
class ConnectionSecretsTest extends HephaestusArchitectureTest {
    /** Long enough for a record that demands a length. The name of the part follows, so that no two secrets are equal. */
    private static final String SECRET = "sentinel-secret-with-32-characters-";

    private static final Pattern SECRET_NAME = Pattern.compile(
            ".*(token|secret|password|apiKey|privateKey|signingKey)(previous)?|code|key", Pattern.CASE_INSENSITIVE);

    private static final Set<String> CREATION =
            Set.of(BASE_PACKAGE + ".workspaces.dto", BASE_PACKAGE + ".workspaces.spi");

    static Stream<Class<?>> recordsWithASecret() {
        return classes.stream()
                .filter(type -> type.getPackageName().startsWith(BASE_PACKAGE + ".connections")
                        || CREATION.contains(type.getPackageName()))
                .<Class<?>>map(JavaClass::reflect)
                .filter(Class::isRecord)
                .filter(type -> Arrays.stream(type.getRecordComponents()).anyMatch(ConnectionSecretsTest::isSecret));
    }

    @ParameterizedTest
    @MethodSource("recordsWithASecret")
    void shouldPrintNoSecret(Class<?> type) throws ReflectiveOperationException {
        var components = List.of(type.getRecordComponents());
        var constructor = type.getDeclaredConstructor(
                components.stream().map(RecordComponent::getType).toArray(Class<?>[]::new));
        constructor.setAccessible(true);

        var printed = constructor
                .newInstance(
                        components.stream().map(ConnectionSecretsTest::value).toArray())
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
                        WebhookRoutingProperties.class);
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
        return component.getType() == String.class
                && SECRET_NAME.matcher(component.getName()).matches();
    }

    private static @Nullable Object value(RecordComponent component) {
        Class<?> type = component.getType();
        if (type == String.class) return isSecret(component) ? SECRET + component.getName() : "example";
        if (type == boolean.class) return false;
        if (type == int.class) return 1;
        if (type == long.class) return 1L;
        return null;
    }
}
