package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a fact about an erased Slack channel or a changed Slack message may name. */
class PrivacyJournalSlackChannelReferencesTest extends BaseUnitTest {

    private static final Instant ERASED_AT = Instant.parse("2026-01-02T00:00:00Z");

    @Test
    void shouldAdmitTheDecisionWhetherTheChannelWasCollected() {
        assertThatCode(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SLACK_CHANNEL_ERASED,
                        Map.of(
                                "workspaceId",
                                3L,
                                "channelId",
                                "C0123456789",
                                "erasedAt",
                                ERASED_AT,
                                "copiesErasedThrough",
                                ERASED_AT,
                                "collected",
                                true)))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseADecisionThatIsNotABoolean() {
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SLACK_CHANNEL_ERASED,
                        Map.of("workspaceId", 3L, "channelId", "C0123456789", "collected", "true")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** A message that only a session holds has the time of the change instead of an ID. */
    @Test
    void shouldNameAChangedMessageByItsWholePlace() {
        var kind = PrivacyJournalKind.SLACK_MESSAGE_CHANGED;
        Map<String, Object> stored = Map.of(
                "workspaceId",
                3L,
                "messageId",
                5L,
                "slackTeamId",
                "T1",
                "channelId",
                "C1",
                "message",
                "1700000000.000001",
                "change",
                "EDITED");
        Map<String, Object> placed = Map.of(
                "workspaceId",
                3L,
                "slackTeamId",
                "T1",
                "channelId",
                "D1",
                "message",
                "1700000000.000001",
                "through",
                ERASED_AT,
                "change",
                "DELETED");
        assertThatCode(() -> PrivacyJournalReferences.validate(kind, stored)).doesNotThrowAnyException();
        assertThatCode(() -> PrivacyJournalReferences.validate(kind, placed)).doesNotThrowAnyException();

        Map<String, Object> shown = new HashMap<>(stored);
        shown.putAll(
                Map.of("change", "DELETED", "itemId", 9L, "postedAt", ERASED_AT, "copiesErasedThrough", ERASED_AT));
        assertThatCode(() -> PrivacyJournalReferences.validate(kind, shown)).doesNotThrowAnyException();
        for (var wrong : List.of(Map.of("change", "EDITED"), Map.of("itemId", 0L))) {
            var refused = new HashMap<>(shown);
            refused.putAll(wrong);
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(kind, refused))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (String missing : List.of("messageId", "itemId", "postedAt", "copiesErasedThrough")) {
            var part = new HashMap<>(shown);
            part.remove(missing);
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(kind, part))
                    .as(missing)
                    .isInstanceOf(IllegalArgumentException.class);
        }

        var both = new HashMap<>(placed);
        both.put("messageId", 5L);
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(kind, both))
                .isInstanceOf(IllegalArgumentException.class);
        for (String missing : List.of("slackTeamId", "channelId", "message")) {
            var part = new HashMap<>(stored);
            part.remove(missing);
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(kind, part))
                    .as(missing)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (String missing : placed.keySet()) {
            var part = new HashMap<>(placed);
            part.remove(missing);
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(kind, part))
                    .as(missing)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
