package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** What a fact about deleted questions names, and what a restore replays from it. */
class PrivacyJournalPersonalQuestionsTest extends BaseUnitTest {
    private static final PrivacyJournalKind KIND = PrivacyJournalKind.PERSONAL_QUESTIONS_DELETED;
    private static final UUID REQUEST = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private final ObjectMapper mapper = new ObjectMapper();

    private List<PersonDataRecovery.PersonalQuestionsDeletion> replayed(String json) {
        var refs = PrivacyJournalReferences.parse(mapper.readTree(json), mapper.reader());
        PrivacyJournalReferences.validate(KIND, refs);
        return RecoveryOrder.personalQuestionsDeletions(
                List.of(new PersonDataRecovery.Replay(UUID.randomUUID(), KIND, refs, Instant.EPOCH)));
    }

    @Test
    void shouldReplayTheRequestsThatTheFactNames() {
        assertThat(replayed("{\"accountId\":4,\"requestIds\":[\"" + REQUEST + "\"]}"))
                .containsExactly(new PersonDataRecovery.PersonalQuestionsDeletion(4, List.of(REQUEST)));
    }

    @Test
    void shouldRefuseAFactThatNamesNoUsableRequests() {
        for (String refs : List.of(
                "{\"accountId\":4}",
                "{\"accountId\":4,\"requestIds\":\"" + REQUEST + "\"}",
                "{\"accountId\":4,\"requestIds\":[7]}",
                "{\"requestIds\":[\"" + REQUEST + "\"]}")) {
            assertThatThrownBy(() -> replayed(refs)).as(refs).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
