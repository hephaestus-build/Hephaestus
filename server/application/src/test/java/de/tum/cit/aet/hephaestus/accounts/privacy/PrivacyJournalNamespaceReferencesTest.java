package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

/** What a fact about an erased workspace namespace names, and what recovery replays from it. */
class PrivacyJournalNamespaceReferencesTest extends BaseUnitTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private PersonDataRecovery.Replay replay(String refs) {
        Map<String, Object> parsed = PrivacyJournalReferences.parse(mapper.readTree(refs), mapper.reader());
        PrivacyJournalReferences.validate(PrivacyJournalKind.NAMESPACE_ERASED, parsed);
        return new PersonDataRecovery.Replay(
                UUID.randomUUID(), PrivacyJournalKind.NAMESPACE_ERASED, parsed, null, null);
    }

    @Test
    void shouldReplayTheConnectionsThatTheFactLists() {
        assertThat(RecoveryOrder.connectionIds(replay("{\"workspaceId\":3,\"connectionIds\":[7,8]}")))
                .containsExactly(7L, 8L);
        assertThat(RecoveryOrder.connectionIds(replay("{\"workspaceId\":3,\"connectionIds\":[]}")))
                .as("only the workspace carried the login")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"workspaceId\":3}",
                "{\"connectionIds\":[7]}",
                "{\"workspaceId\":3,\"connectionIds\":7}",
                "{\"workspaceId\":3,\"connectionIds\":[0]}",
                "{\"workspaceId\":3,\"connectionIds\":[1.5]}",
                "{\"workspaceId\":3,\"connectionIds\":[\"7\"]}",
                "{\"workspaceId\":3,\"connectionIds\":[null]}",
                "{\"workspaceId\":3,\"connectionIds\":[7],\"connectionId\":7}"
            })
    void shouldRefuseAFactThatDoesNotListWholeConnectionIds(String refs) {
        assertThatThrownBy(() -> replay(refs)).isInstanceOf(IllegalArgumentException.class);
    }
}
