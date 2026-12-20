package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a fact about an erased Slack channel may name. */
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
}
