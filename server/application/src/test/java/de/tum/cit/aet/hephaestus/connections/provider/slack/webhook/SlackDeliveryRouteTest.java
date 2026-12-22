package de.tum.cit.aet.hephaestus.connections.provider.slack.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class SlackDeliveryRouteTest extends BaseUnitTest {

    @ParameterizedTest
    @CsvSource({
        "slack.T1.workspace.app_uninstalled, true",
        "slack.T1.workspace.tokens_revoked, true",
        "slack.T1.workspace.team_rename, false",
        "slack.T1.C1.message, false",
        "slack.T1.C1.app_uninstalled, false",
        "slack.T1.workspace.app_uninstalled.message, false",
        "outline.workspace.workspace.app_uninstalled, false"
    })
    void shouldNameOnlySlacksRemovalNotices(String subject, boolean expected) {
        assertThat(subject.matches(new SlackDeliveryRoute().removalNotice())).isEqualTo(expected);
    }

    @Test
    void shouldReceiveOnlyTheEventsOfItsOwnTeam() {
        assertThat(new SlackDeliveryRoute().filters(connection("T1"), new Admitted(1L, null)))
                .containsExactly("slack.T1.>");
    }

    /** {@code EventSubject} throws for a filter without a team. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void shouldReceiveNothingWithoutATeam(@Nullable String team) {
        assertThat(new SlackDeliveryRoute().filters(connection(team), new Admitted(1L, null)))
                .isEmpty();
    }

    private static ConnectionView connection(@Nullable String team) {
        return new ConnectionView(
                7L, IntegrationKind.SLACK, ConnectionState.ACTIVE, new SlackConfig(team, null, null), team, null);
    }
}
