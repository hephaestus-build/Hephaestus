package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What a fact about team projects in the journal of an earlier release may name. */
class PrivacyJournalTeamReferencesTest extends BaseUnitTest {

    private static final UUID TEAM = UUID.randomUUID();

    @Test
    void shouldAdmitTheIdsOfARemovedTeamAndOfARemovedMember() {
        assertThatCode(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.TEAM_REMOVED, Map.of("workspaceId", 3L, "teamId", TEAM)))
                .doesNotThrowAnyException();
        assertThatCode(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.TEAM_MEMBER_REMOVED,
                        Map.of("workspaceId", 3L, "teamId", TEAM, "accountId", 57L)))
                .doesNotThrowAnyException();
    }

    /** Recovery stops at a fact that it cannot read, so these stay readable. */
    @Test
    void shouldAdmitAChangedWorkEndWithItsDaysAndItsTeam() {
        assertThatCode(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.TEAM_WORK_END_CHANGED,
                        Map.of(
                                "workspaceId",
                                3L,
                                "endScope",
                                "TEAM_PROJECT",
                                "teamId",
                                TEAM,
                                "cleared",
                                false,
                                "endsOnDay",
                                20_877L,
                                "keepUntilDay",
                                21_062L)))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseAMissingOrForeignReference() {
        for (Map<String, Object> references : List.<Map<String, Object>>of(
                Map.of("workspaceId", 3L),
                Map.of("workspaceId", 3L, "teamId", 7L),
                Map.of("workspaceId", 3L, "teamId", TEAM, "accountId", 57L))) {
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(PrivacyJournalKind.TEAM_REMOVED, references))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> PrivacyJournalReferences.validate(
                        PrivacyJournalKind.TEAM_MEMBER_REMOVED, Map.of("workspaceId", 3L, "teamId", TEAM)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
