package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** When an event tells about a webhook that is not confirmed. An email goes out for each event. */
class ConnectionProblemServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long CONNECTION = 5L;

    private final Connection connection =
            new Connection(WORKSPACE, IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.invalid", 42L, null));
    private final List<Object> events = new ArrayList<>();
    private final Clock clock = mock();
    private Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private ConnectionProblemService problems;

    @BeforeEach
    void connect() {
        ReflectionTestUtils.setField(connection, "id", CONNECTION);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        ConnectionRepository connections = mock();
        lenient()
                .when(connections.findByIdAndWorkspaceId(CONNECTION, WORKSPACE))
                .thenReturn(Optional.of(connection));
        lenient().when(clock.instant()).thenAnswer(call -> now);
        problems =
                new ConnectionProblemService(connections, mock(), mock(), mock(), events::add, clock, mock(), mock());
    }

    @Test
    void shouldShowAWebhookWithoutAnAnswerAndTellNobody() {
        noAnswer();

        assertThat(connection.hasReported(ConnectionProblemType.WEBHOOK_UNAVAILABLE))
                .isTrue();
        assertThat(connection.projectsWithoutWebhook()).containsExactly(7L);
        assertThat(events).isEmpty();
    }

    @Test
    void shouldTellOnceWhenTheProviderGivesNoAnswerForAnHour() {
        noAnswer();
        pass(Duration.ofMinutes(59));
        noAnswer();
        assertThat(events).isEmpty();

        pass(Duration.ofMinutes(1));
        noAnswer();
        pass(Duration.ofHours(1));
        noAnswer();

        assertThat(changes()).singleElement().satisfies(change -> {
            assertThat(change.recovered()).isFalse();
            assertThat(change.occurredAt()).isEqualTo(Instant.parse("2026-01-01T01:00:00Z"));
            assertThat(problems.isCurrent(change)).isTrue();
        });
    }

    @Test
    void shouldTellAtOnceAboutARefusalAfterTheProviderGaveNoAnswer() {
        noAnswer();

        refusal();
        refusal();

        assertThat(changes())
                .singleElement()
                .satisfies(change -> assertThat(problems.isCurrent(change)).isTrue());
        assertThat(connection.getProblems())
                .extractingByKey(ConnectionProblemType.WEBHOOK_UNAVAILABLE)
                .extracting(Connection.ReportedProblem::since)
                .as("the page still says when it began")
                .isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void shouldTellAboutTheEndOnlyWhenItToldAboutTheProblem() {
        noAnswer();
        end();
        assertThat(connection.hasReported(ConnectionProblemType.WEBHOOK_UNAVAILABLE))
                .isFalse();
        assertThat(events).isEmpty();

        refusal();
        end();
        assertThat(changes())
                .extracting(ConnectionProblemChangedEvent::recovered)
                .containsExactly(false, true);
    }

    private void noAnswer() {
        problems.reportUnconfirmedWebhooks(connection.fencingToken(), WORKSPACE, Set.of(7L), false);
    }

    private void refusal() {
        problems.reportUnconfirmedWebhooks(connection.fencingToken(), WORKSPACE, Set.of(7L), true);
    }

    private void end() {
        problems.observeWebhooks(connection.fencingToken(), WORKSPACE, ConnectionProblemType.WEBHOOK_UNAVAILABLE, true);
    }

    private void pass(Duration duration) {
        now = now.plus(duration);
    }

    private List<ConnectionProblemChangedEvent> changes() {
        return events.stream().map(ConnectionProblemChangedEvent.class::cast).toList();
    }
}
