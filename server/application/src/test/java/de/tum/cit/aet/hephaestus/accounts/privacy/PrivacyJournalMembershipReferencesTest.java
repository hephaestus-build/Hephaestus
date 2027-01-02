package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The journal event of an ended membership is enough to end it again after a restore, and carries no free text. */
class PrivacyJournalMembershipReferencesTest extends BaseUnitTest {

    @ParameterizedTest
    @ValueSource(strings = {"PERSON", "ADMIN", "PROVIDER"})
    void shouldNameWhoEndedTheMembershipInTheJournalEvent(String endedBy) {
        Map<String, Object> refs = Map.of("workspaceId", 3L, "accountId", 57L, "endedBy", endedBy);

        assertThat(PrivacyJournalReferences.logTargetIds(refs)).isEqualTo(refs);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "admin", "someone@example.com"})
    void shouldKeepAnyOtherTextOutOfTheJournalEvent(String endedBy) {
        assertThat(PrivacyJournalReferences.logTargetIds(Map.of("workspaceId", 3L, "endedBy", endedBy)))
                .isEqualTo(Map.of("workspaceId", 3L));
    }
}
