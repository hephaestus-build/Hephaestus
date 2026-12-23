package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class RecoveryOrderTest {

    @Test
    void shouldReplayInStepOrderThenByRecordingTimeThenByEntryId() {
        var earlier = Instant.parse("2026-11-24T12:00:00Z");
        var later = earlier.plusSeconds(1);
        var person = replay("00000000-0000-4000-8000-000000000001", PrivacyJournalKind.PERSON_ERASED, earlier);
        var laterPurge = replay("00000000-0000-4000-8000-000000000002", PrivacyJournalKind.WORKSPACE_PURGED, later);
        var handPurge = replay("00000000-0000-4000-8000-000000000003", PrivacyJournalKind.WORKSPACE_PURGED, null);
        var firstPurge = replay("00000000-0000-4000-8000-000000000005", PrivacyJournalKind.WORKSPACE_PURGED, earlier);
        var tiedPurge = replay("00000000-0000-4000-8000-000000000004", PrivacyJournalKind.WORKSPACE_PURGED, earlier);
        var disconnect = replay("00000000-0000-4000-8000-000000000006", PrivacyJournalKind.CONNECTION_ERASED, later);

        assertThat(RecoveryOrder.sorted(List.of(person, laterPurge, handPurge, firstPurge, tiedPurge, disconnect)))
                .as("a disconnect comes before a purge, and a hand fact without a recording time comes last")
                .containsExactly(disconnect, tiedPurge, firstPurge, laterPurge, handPurge, person);
    }

    @Test
    void shouldReplayTheRemainingKindsInTheirStepOrder() {
        assertThat(RecoveryOrder.STEPS)
                .as("a connection that was erased after its removal keeps no erasure date")
                .containsSubsequence(PrivacyJournalKind.CONNECTION_REMOVED, PrivacyJournalKind.CONNECTION_ERASED)
                .containsSubsequence(
                        PrivacyJournalKind.WORKSPACE_PURGED,
                        PrivacyJournalKind.PERSON_ERASED,
                        PrivacyJournalKind.NAMESPACE_ERASED)
                .containsSubsequence(
                        PrivacyJournalKind.SLACK_MESSAGE_CHANGED,
                        PrivacyJournalKind.SLACK_PARTICIPANT_WITHDRAWN,
                        PrivacyJournalKind.REPOSITORY_REMOVED,
                        PrivacyJournalKind.PERSON_ERASED,
                        PrivacyJournalKind.LOGIN_PROVIDER_DELETED,
                        PrivacyJournalKind.CONSENT_WITHDRAWN,
                        PrivacyJournalKind.RESEARCH_REMOVAL_OWED,
                        PrivacyJournalKind.RESEARCH_REMOVAL_RECORDED,
                        PrivacyJournalKind.RESEARCH_MAPPING_ERASED)
                .doesNotHaveDuplicates();
    }

    @Test
    void shouldReadEachWorkEndChangeInRecordingOrderAfterThePurges() {
        var earlier = Instant.parse("2026-11-24T12:00:00Z");
        var set = new Replay(
                UUID.fromString("00000000-0000-4000-8000-000000000007"),
                PrivacyJournalKind.TEAM_WORK_END_CHANGED,
                Map.of(
                        "workspaceId",
                        3L,
                        "endScope",
                        "WORKSPACE",
                        "cleared",
                        false,
                        "endsOnDay",
                        LocalDate.of(2027, 2, 28).toEpochDay(),
                        "keepUntilDay",
                        LocalDate.of(2027, 8, 29).toEpochDay()),
                earlier);
        var clear = new Replay(
                UUID.fromString("00000000-0000-4000-8000-000000000008"),
                PrivacyJournalKind.TEAM_WORK_END_CHANGED,
                Map.of("workspaceId", 3L, "endScope", "WORKSPACE", "cleared", true),
                earlier.minusSeconds(1));
        UUID team = UUID.fromString("2f0b9c41-6d2a-4b7e-9f35-1a8c4d6e0b92");
        var project = new Replay(
                UUID.fromString("00000000-0000-4000-8000-000000000009"),
                PrivacyJournalKind.TEAM_WORK_END_CHANGED,
                Map.of("workspaceId", 3L, "endScope", "TEAM_PROJECT", "teamId", team, "cleared", true),
                earlier.minusSeconds(2));

        assertThat(RecoveryOrder.workEndChanges(RecoveryOrder.sorted(List.of(set, clear, project))))
                .containsExactly(
                        new PersonDataRecovery.WorkEndChange(3L, team, null, null),
                        new PersonDataRecovery.WorkEndChange(3L, null, null, null),
                        new PersonDataRecovery.WorkEndChange(
                                3L, null, LocalDate.of(2027, 2, 28), Instant.parse("2027-08-29T00:00:00Z")));
        assertThat(RecoveryOrder.STEPS.indexOf(PrivacyJournalKind.TEAM_WORK_END_CHANGED))
                .as("a purged workspace keeps no default project end")
                .isGreaterThan(RecoveryOrder.STEPS.indexOf(PrivacyJournalKind.WORKSPACE_PURGED));
    }

    /** A reconnect kept the data, so the date of the removal before it must not erase the data again. */
    @Test
    void shouldReplayOnlyTheEndsThatNoLaterReconnectUndid() {
        var start = Instant.parse("2026-11-24T12:00:00Z");
        var undone = connectionFact(PrivacyJournalKind.CONNECTION_REMOVED, 5L, start);
        var kept = connectionFact(PrivacyJournalKind.CONNECTION_KEPT, 5L, start.plusSeconds(1));
        var last = connectionFact(PrivacyJournalKind.CONNECTION_REMOVED, 5L, start.plusSeconds(2));
        var other = connectionFact(PrivacyJournalKind.CONNECTION_REMOVED, 6L, start);
        var untimed = connectionFact(PrivacyJournalKind.CONNECTION_REMOVED, 5L, null);

        assertThat(RecoveryOrder.connectionEnds(List.of(undone, kept, last, other, untimed)))
                .containsExactly(last, other, untimed);
        assertThat(RecoveryOrder.connectionsKept(List.of(undone, kept, last, other)))
                .as("the connection ended again after the reconnect")
                .isEmpty();
        assertThat(RecoveryOrder.connectionsKept(List.of(undone, kept, other))).containsExactly(kept);
    }

    private static Replay connectionFact(PrivacyJournalKind kind, long connectionId, @Nullable Instant recordedAt) {
        return new Replay(UUID.randomUUID(), kind, Map.of("workspaceId", 3L, "connectionId", connectionId), recordedAt);
    }

    private static Replay replay(String entryId, PrivacyJournalKind kind, @Nullable Instant recordedAt) {
        return new Replay(UUID.fromString(entryId), kind, Map.of(), recordedAt);
    }
}
