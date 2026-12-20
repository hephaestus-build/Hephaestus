package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** What a Slack withdrawal may name: the Slack users of one team that one decision withdrew. */
class PrivacyJournalSlackParticipantReferencesTest extends BaseUnitTest {

    private static final PrivacyJournalKind KIND = PrivacyJournalKind.SLACK_PARTICIPANT_WITHDRAWN;
    private static final Instant DECIDED_AT = Instant.parse("2026-12-17T10:00:00Z");

    @Test
    void shouldAdmitTheSlackUsersOfOneDecisionAndTheOneSlackUserOfAnEarlierRelease() {
        for (Map<String, Object> references : List.of(
                withdrawal("slackUserIds", List.of("U1", "U2", "U3", "U4", "U5")),
                withdrawal("slackUserIds", List.of("U1")),
                // A fact that an earlier release recorded names one Slack user.
                withdrawal("slackUserId", "U1"))) {
            assertThatCode(() -> PrivacyJournalReferences.validate(KIND, references))
                    .as(references.toString())
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void shouldRefuseAWithdrawalThatNamesNoSlackUserOrBothShapes() {
        var both = withdrawal("slackUserIds", List.of("U1"));
        both.put("slackUserId", "U1");
        for (Map<String, Object> references : List.of(
                withdrawal("slackUserIds", List.of()),
                withdrawal("slackUserIds", List.of("U1", " ")),
                withdrawal("slackUserIds", "U1"),
                withdrawal("slackUserId", ""),
                withdrawal("slackTeamId", "T1"),
                both)) {
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(KIND, references))
                    .as(references.toString())
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void shouldReadTheSlackUsersBackAsTheListThatWasWritten() {
        var mapper = JsonMapper.builder().build();
        var written = mapper.readTree("""
                {"workspaceId":3,"slackTeamId":"T1","slackUserIds":["U1","U2"],"scope":"MONITORED_CHANNELS",
                 "decidedAt":"2026-12-17T10:00:00Z"}
                """);

        var references = PrivacyJournalReferences.parse(written, mapper.reader());

        assertThat(references).containsEntry("slackUserIds", List.of("U1", "U2"));
        assertThatCode(() -> PrivacyJournalReferences.validate(KIND, references))
                .doesNotThrowAnyException();
    }

    /** A withdrawal in workspace 3 and team T1, with {@code name} set to {@code value}. */
    private static Map<String, Object> withdrawal(String name, Object value) {
        Map<String, Object> references = new HashMap<>(
                Map.of("workspaceId", 3L, "slackTeamId", "T1", "scope", "MONITORED_CHANNELS", "decidedAt", DECIDED_AT));
        references.put(name, value);
        return references;
    }
}
