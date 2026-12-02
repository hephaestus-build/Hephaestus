package de.tum.cit.aet.hephaestus.core.privacy;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a fact that a person's Slack replies are settled may name (#5979): the person, and nothing else. */
class PrivacyJournalSettledRepliesReferencesTest extends BaseUnitTest {

    @Test
    void shouldAdmitAnAccountWithoutIdentities() {
        assertThatCode(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SLACK_REPLIES_SETTLED, Map.of("accountId", 7L, "identities", List.of())))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseAFactThatNamesNoPerson() {
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SLACK_REPLIES_SETTLED, Map.of("identities", List.of())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseAResolutionOfTheCopies() {
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SLACK_REPLIES_SETTLED,
                        Map.of("accountId", 7L, "identities", List.of(), "externalCopiesRemoved", true)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
