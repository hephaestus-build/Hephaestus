package de.tum.cit.aet.hephaestus.core.privacy;

import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.ACCOUNT_ERASED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.ACCOUNT_SUSPENDED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.COLLECTION_ERASED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.CONNECTION_ERASED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.CONSENT_WITHDRAWN;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.CONVERSATION_ENTRIES_DELETED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.ENTRY_DELETED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.MEMBERSHIP_ENDED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.PERSON_ERASED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.RECORD_DELETED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.SESSION_REVOKED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.SLACK_CHANNEL_ERASED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.SLACK_MESSAGE_CHANGED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.SLACK_REPLIES_SETTLED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.TEAM_MEMBER_REMOVED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.TEAM_REMOVED;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.TEAM_VERSION_WITHDRAWN;
import static de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind.WORKSPACE_PURGED;

import de.tum.cit.aet.hephaestus.core.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationEntriesDeleted;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The order in which recovery replays journal kinds, and the step arguments that each kind's references give. A kind
 * that is not listed has no recovery step: a replayed fact of that kind stops startup before any step runs.
 */
final class RecoveryOrder {

    /** A membership end replays as a departure, which withdraws the team work that the person submitted there. */
    static final List<PrivacyJournalKind> STEPS = List.of(
            CONNECTION_ERASED,
            WORKSPACE_PURGED,
            COLLECTION_ERASED,
            ENTRY_DELETED,
            RECORD_DELETED,
            TEAM_VERSION_WITHDRAWN,
            MEMBERSHIP_ENDED,
            TEAM_REMOVED,
            TEAM_MEMBER_REMOVED,
            // After the team steps and the single message deletes, whose rows it may name again.
            CONVERSATION_ENTRIES_DELETED,
            SLACK_CHANNEL_ERASED,
            SLACK_MESSAGE_CHANGED,
            // Names the replies that the people step may settle, by digest; it has no step of its own.
            SLACK_REPLIES_SETTLED,
            PERSON_ERASED,
            ACCOUNT_ERASED,
            ACCOUNT_SUSPENDED,
            SESSION_REVOKED,
            CONSENT_WITHDRAWN);

    private static final Comparator<Replay> ORDER = Comparator.<Replay>comparingInt(
                    replay -> STEPS.indexOf(replay.kind()))
            .thenComparing(Replay::recordedAt, Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
            .thenComparing(Replay::entryId);

    private RecoveryOrder() {}

    static List<Replay> sorted(List<Replay> replays) {
        return replays.stream().sorted(ORDER).toList();
    }

    static List<Replay> of(List<Replay> replays, PrivacyJournalKind kind) {
        return replays.stream().filter(replay -> replay.kind() == kind).toList();
    }

    static long id(Replay fact, String name) {
        return (Long) Objects.requireNonNull(fact.refs().get(name));
    }

    static UUID uuid(Replay fact, String name) {
        return (UUID) Objects.requireNonNull(fact.refs().get(name));
    }

    static List<PersonDataRecovery.NativeIdentity> identities(Replay person) {
        return ((List<?>) Objects.requireNonNull(person.refs().get("identities")))
                .stream().map(PersonDataRecovery.NativeIdentity.class::cast).toList();
    }

    static List<PersonDataRecovery.MessageDeletion> messageDeletions(List<Replay> replays) {
        return of(replays, ENTRY_DELETED).stream()
                .map(fact -> new PersonDataRecovery.MessageDeletion(id(fact, "workspaceId"), uuid(fact, "entryId")))
                .toList();
    }

    static List<ConversationEntriesDeleted> conversationDeletions(List<Replay> replays) {
        return of(replays, CONVERSATION_ENTRIES_DELETED).stream()
                .map(fact -> new ConversationEntriesDeleted(
                        (Long) fact.refs().get("workspaceId"),
                        uuids(fact, "entryIds"),
                        uuids(fact, "residueIds"),
                        uuids(fact, "conversationIds"),
                        uuids(fact, "mentorMessageIds"),
                        uuids(fact, "mentorPlaceIds"),
                        uuids(fact, "mentorSourceIds"),
                        uuids(fact, "mentorRequestIds")))
                .toList();
    }

    /** A listed id reference, or none when the fact does not name that list. */
    private static List<UUID> uuids(Replay fact, String name) {
        return fact.refs().get(name) instanceof List<?> ids
                ? ids.stream().map(UUID.class::cast).toList()
                : List.of();
    }

    static Set<UUID> recordDeletions(List<Replay> replays) {
        Set<UUID> records = new LinkedHashSet<>();
        for (var fact : of(replays, RECORD_DELETED)) records.add(uuid(fact, "recordId"));
        return records;
    }

    static List<PersonDataRecovery.TeamVersionWithdrawal> withdrawals(List<Replay> replays) {
        return of(replays, TEAM_VERSION_WITHDRAWN).stream()
                .map(fact ->
                        new PersonDataRecovery.TeamVersionWithdrawal(id(fact, "workspaceId"), uuid(fact, "versionId")))
                .toList();
    }

    static List<PersonDataRecovery.WorkspaceDeparture> departures(List<Replay> replays) {
        return of(replays, MEMBERSHIP_ENDED).stream()
                .map(fact -> new PersonDataRecovery.WorkspaceDeparture(id(fact, "workspaceId"), id(fact, "accountId")))
                .toList();
    }

    static List<PersonDataRecovery.TeamRemoval> teamRemovals(List<Replay> replays) {
        return of(replays, TEAM_REMOVED).stream()
                .map(fact -> new PersonDataRecovery.TeamRemoval(id(fact, "workspaceId"), uuid(fact, "teamId")))
                .toList();
    }

    static List<PersonDataRecovery.TeamMemberRemoval> teamMemberRemovals(List<Replay> replays) {
        return of(replays, TEAM_MEMBER_REMOVED).stream()
                .map(fact -> new PersonDataRecovery.TeamMemberRemoval(
                        id(fact, "workspaceId"), uuid(fact, "teamId"), id(fact, "accountId")))
                .toList();
    }
}
