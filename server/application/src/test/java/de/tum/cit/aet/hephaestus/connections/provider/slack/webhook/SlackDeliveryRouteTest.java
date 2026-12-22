package de.tum.cit.aet.hephaestus.connections.provider.slack.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
}
