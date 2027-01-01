package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataReplyDeletions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * What a fact that a person's Slack replies are settled may name (#5979): the person, and each settled reply by digest
 * only.
 */
class PrivacyJournalSettledRepliesReferencesTest extends BaseUnitTest {

    private static final String DIGEST = PersonDataReplyDeletions.digest(3, "slack:T0/C0/1700000000.000100");

    @Test
    void shouldAdmitAnAccountWithoutIdentities() {
        assertThatCode(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SLACK_REPLIES_SETTLED,
                        Map.of("accountId", 7L, "identities", List.of(), "replyDigests", List.of(DIGEST))))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseAFactThatNamesNoPerson() {
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SLACK_REPLIES_SETTLED,
                        Map.of("identities", List.of(), "replyDigests", List.of(DIGEST))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseAResolutionOfTheCopies() {
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SLACK_REPLIES_SETTLED,
                        Map.of(
                                "accountId",
                                7L,
                                "identities",
                                List.of(),
                                "replyDigests",
                                List.of(DIGEST),
                                "externalCopiesRemoved",
                                true)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseAFactThatNamesNoReply() {
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SLACK_REPLIES_SETTLED, Map.of("accountId", 7L, "identities", List.of())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SLACK_REPLIES_SETTLED,
                        Map.of("accountId", 7L, "identities", List.of(), "replyDigests", List.of())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseALocatorInPlaceOfItsDigest() {
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.SLACK_REPLIES_SETTLED,
                        Map.of(
                                "accountId",
                                7L,
                                "identities",
                                List.of(),
                                "replyDigests",
                                List.of("slack:T0/C0/1700000000.000100"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** A journal written by one release must replay on the next: the digest's input and encoding never change. */
    @Test
    void shouldDigestTheWorkspaceALineBreakAndTheLocator() {
        assertThat(DIGEST).isEqualTo("397590a8c2a0a1fef5647122a9f062c50fe69088aeca1f65ee1b40cfc00db5be");
    }

    @Test
    void shouldNameTheSameLocatorInAnotherWorkspaceByAnotherDigest() {
        assertThat(PersonDataReplyDeletions.digest(4, "slack:T0/C0/1700000000.000100"))
                .matches("[0-9a-f]{64}")
                .isNotEqualTo(DIGEST);
    }
}
