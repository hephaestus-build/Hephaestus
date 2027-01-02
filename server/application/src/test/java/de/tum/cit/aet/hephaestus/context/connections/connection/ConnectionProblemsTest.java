package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.connection.Connection.ReportedProblem;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblems.Facts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.CredentialUse;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.EnumSource.Mode;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.ObjectMapper;

class ConnectionProblemsTest extends BaseUnitTest {
    private static final Instant UNREADABLE = Instant.parse("2026-09-01T00:00:00Z");
    private static final Instant REPORTED = Instant.parse("2026-09-02T00:00:00Z");

    /** Every type but the first, which has a column of its own. */
    private static final ConnectionProblemType[] REPORTED_TYPES =
            Arrays.copyOfRange(ConnectionProblemType.values(), 1, ConnectionProblemType.values().length);

    private static final Facts GITLAB = working(CredentialUse.PASTED);
    private static final Facts SLACK = working(CredentialUse.ISSUED);
    private static final Facts APP = working(CredentialUse.IDENTITY);

    @Test
    void shouldFindNothingWrongWhenNoRecordSaysSo() {
        assertThat(ConnectionProblems.first(GITLAB)).isNull();
        assertThat(ConnectionProblems.first(SLACK)).isNull();
    }

    @ParameterizedTest
    @EnumSource(mode = Mode.EXCLUDE, names = "ACTIVE")
    void shouldFindNothingWrongWhileNothingRunsOnTheConnection(ConnectionState state) {
        assertThat(ConnectionProblems.first(
                        new Facts(state, CredentialUse.PASTED, UNREADABLE, reports(REPORTED_TYPES))))
                .isNull();
    }

    @Test
    void shouldReportTheUnreadableCredentialBeforeEverythingElse() {
        assertThat(ConnectionProblems.first(reported(GITLAB, UNREADABLE, REPORTED_TYPES)))
                .isEqualTo(new ConnectionProblem(
                        ConnectionProblemType.CREDENTIAL_UNREADABLE,
                        ConnectionProblemAction.REPLACE_TOKEN,
                        UNREADABLE,
                        Set.of()));
    }

    /** The installation runs on its id, so only what GitHub reports about it is a problem. */
    @Test
    void shouldIgnoreTheUnreadableBlobOfAnInstallation() {
        assertThat(ConnectionProblems.first(reported(APP, UNREADABLE))).isNull();
        assertThat(ConnectionProblems.first(reported(APP, UNREADABLE, ConnectionProblemType.PROVIDER_SUSPENDED)))
                .isEqualTo(new ConnectionProblem(
                        ConnectionProblemType.PROVIDER_SUSPENDED,
                        ConnectionProblemAction.RESTORE_AT_PROVIDER,
                        REPORTED,
                        Set.of()));
    }

    /** The rows are in the order in which a page shows them, and each one is reported with all that come after it. */
    @ParameterizedTest
    @CsvSource({
        "PROVIDER_SUSPENDED, RESTORE_AT_PROVIDER",
        "PROVIDER_REFUSED, ASK_OPERATOR",
        "CREDENTIAL_REFUSED, REPLACE_TOKEN",
        "CREDENTIAL_SHARED, REPLACE_TOKEN",
        "CREDENTIAL_EXPIRING, REPLACE_TOKEN",
        "WEBHOOK_UNAVAILABLE, GRANT_WEBHOOK_ACCESS",
        "WEBHOOK_AT_OTHER_ADDRESS, ASK_OPERATOR",
        "WEBHOOK_CONNECTION_ERROR, ASK_OPERATOR",
        "WEBHOOK_HTTP_ERROR, ASK_OPERATOR"
    })
    void shouldShowTheFirstOfSeveralProblems(ConnectionProblemType first, ConnectionProblemAction action) {
        var fromFirst =
                EnumSet.range(first, ConnectionProblemType.WEBHOOK_HTTP_ERROR).toArray(ConnectionProblemType[]::new);
        assertThat(ConnectionProblems.first(reported(GITLAB, null, fromFirst)))
                .isEqualTo(new ConnectionProblem(first, action, REPORTED, Set.of()));
    }

    @Test
    void shouldKeepEachProblemInTheOrderInWhichAPageShowsThem() {
        assertThat(ConnectionProblems.of(reported(GITLAB, UNREADABLE, REPORTED_TYPES)))
                .extracting(ConnectionProblem::type)
                .containsExactly(ConnectionProblemType.values());
        assertThat(ConnectionProblems.of(reported(APP, UNREADABLE, REPORTED_TYPES)))
                .extracting(ConnectionProblem::type)
                .containsExactly(REPORTED_TYPES);
    }

    @Test
    void shouldShowAFailedDeliveryBeforeARefusalOfSomeProjects() {
        var facts = new Facts(
                ConnectionState.ACTIVE,
                CredentialUse.PASTED,
                null,
                Map.of(
                        ConnectionProblemType.WEBHOOK_UNAVAILABLE,
                        new ReportedProblem(REPORTED, 1, Set.of(7L), true),
                        ConnectionProblemType.WEBHOOK_HTTP_ERROR,
                        new ReportedProblem(REPORTED, 2, Set.of(), true)));

        assertThat(ConnectionProblems.first(facts))
                .isNotNull()
                .extracting(ConnectionProblem::type)
                .isEqualTo(ConnectionProblemType.WEBHOOK_HTTP_ERROR);
    }

    @Test
    void shouldReadAProblemOfAnEarlierReleaseAsAnnouncedAndWithoutProjects() {
        assertThat(new ObjectMapper().readValue("{\"since\":null,\"revision\":3}", ReportedProblem.class))
                .isEqualTo(new ReportedProblem(null, 3, Set.of(), true));
    }

    @Test
    void shouldStoreWhetherAnEventToldAboutTheProblem() {
        var json = new ObjectMapper();
        var silent = new ReportedProblem(REPORTED, 3, Set.of(7L), false);
        assertThat(json.readValue(json.writeValueAsString(silent), ReportedProblem.class))
                .isEqualTo(silent);
    }

    @Test
    void shouldKeepTheTimeOpenWhenAnEarlierReleaseDidNotRecordIt() {
        var facts = new Facts(
                ConnectionState.ACTIVE,
                CredentialUse.PASTED,
                null,
                Map.of(ConnectionProblemType.WEBHOOK_HTTP_ERROR, new ReportedProblem(null, 0, Set.of(), true)));
        assertThat(ConnectionProblems.first(facts))
                .isEqualTo(new ConnectionProblem(
                        ConnectionProblemType.WEBHOOK_HTTP_ERROR,
                        ConnectionProblemAction.ASK_OPERATOR,
                        null,
                        Set.of()));
    }

    @Test
    void shouldAskForANewAuthorizationWhereAnAdminHoldsNoToken() {
        assertThat(ConnectionProblems.first(reported(SLACK, null, ConnectionProblemType.CREDENTIAL_REFUSED)))
                .isEqualTo(new ConnectionProblem(
                        ConnectionProblemType.CREDENTIAL_REFUSED,
                        ConnectionProblemAction.RECONNECT,
                        REPORTED,
                        Set.of()));
    }

    @ParameterizedTest
    @MethodSource("configurations")
    void shouldAskForWhatEndsACredentialProblemOfEachTool(ConnectionConfig config, ConnectionProblemAction action) {
        assertThat(ConnectionFixtures.actionOf(ConnectionProblemType.CREDENTIAL_REFUSED, config))
                .isEqualTo(action);
    }

    static Stream<Arguments> configurations() {
        return Stream.of(
                Arguments.of(new GitHubAppConfig(100L, null), ConnectionProblemAction.ASK_OPERATOR),
                Arguments.of(new GitHubPatConfig(null), ConnectionProblemAction.REPLACE_TOKEN),
                Arguments.of(new GitLabConfig("https://gitlab.com", 42L, null), ConnectionProblemAction.REPLACE_TOKEN),
                Arguments.of(new SlackConfig("T1", "Acme", null), ConnectionProblemAction.RECONNECT),
                Arguments.of(
                        new OutlineConfig("https://outline.example.test", null),
                        ConnectionProblemAction.REPLACE_TOKEN));
    }

    private static Facts working(CredentialUse credential) {
        return new Facts(ConnectionState.ACTIVE, credential, null, Map.of());
    }

    private static Facts reported(Facts facts, @Nullable Instant unreadableSince, ConnectionProblemType... problems) {
        return new Facts(facts.state(), facts.credential(), unreadableSince, reports(problems));
    }

    private static Map<ConnectionProblemType, ReportedProblem> reports(ConnectionProblemType... problems) {
        return Arrays.stream(problems)
                .collect(Collectors.toMap(
                        Function.identity(), type -> new ReportedProblem(REPORTED, 1, Set.of(), true)));
    }
}
