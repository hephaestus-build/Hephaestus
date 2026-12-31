package de.tum.cit.aet.hephaestus.accounts.privacy;

import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.ACCOUNT_ERASED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.ACCOUNT_SUSPENDED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.AI_CHOICE_NARROWED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.COLLECTION_ERASED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.CONNECTION_ERASED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.CONNECTION_KEPT;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.CONNECTION_REMOVED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.CONSENT_WITHDRAWN;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.CONVERSATION_DELETED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.ENTRY_DELETED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.LOGIN_PROVIDER_DELETED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.MEMBERSHIP_ENDED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.NAMESPACE_ERASED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.PERSON_ERASED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.RECORD_DELETED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.REPOSITORY_REMOVED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.RESEARCH_DATASET_RELEASED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.RESEARCH_MAPPING_ERASED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.RESEARCH_REMOVAL_OWED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.RESEARCH_REMOVAL_RECORDED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.SESSION_REVOKED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.SLACK_CHANNEL_ERASED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.SLACK_MESSAGE_CHANGED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.SLACK_PARTICIPANT_WITHDRAWN;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.SLACK_REPLIES_SETTLED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.TEAM_MEMBER_REMOVED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.TEAM_REMOVED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.TEAM_VERSION_WITHDRAWN;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.TEAM_WORK_END_CHANGED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.WORKSPACE_DELETION_REQUESTED;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind.WORKSPACE_PURGED;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The order in which recovery replays journal kinds, and the step arguments that each kind's references give. A kind
 * that is not listed has no recovery step: a replayed fact of that kind stops startup before any step runs.
 */
final class RecoveryOrder {

    /**
     * A connection's removal replays before its erasure, so a connection that was erased later keeps no date. A
     * membership end replays when the fact names who ended it.
     */
    static final List<PrivacyJournalKind> STEPS = List.of(
            CONNECTION_REMOVED,
            // Cancels the removal before it, and moves the date of a connection that the restore holds as ended.
            CONNECTION_KEPT,
            CONNECTION_ERASED,
            WORKSPACE_PURGED,
            WORKSPACE_DELETION_REQUESTED,
            COLLECTION_ERASED,
            ENTRY_DELETED,
            CONVERSATION_DELETED,
            RECORD_DELETED,
            MEMBERSHIP_ENDED,
            // The upgrade deleted team projects, also in a restored database, so these have no step of their own.
            TEAM_VERSION_WITHDRAWN,
            TEAM_REMOVED,
            TEAM_MEMBER_REMOVED,
            TEAM_WORK_END_CHANGED,
            SLACK_CHANNEL_ERASED,
            SLACK_MESSAGE_CHANGED,
            SLACK_PARTICIPANT_WITHDRAWN,
            REPOSITORY_REMOVED,
            // Names the replies that the people step may settle, by digest; it has no step of its own.
            SLACK_REPLIES_SETTLED,
            PERSON_ERASED,
            ACCOUNT_ERASED,
            // After the people, who find their own workspaces by the login that this step removes.
            NAMESPACE_ERASED,
            ACCOUNT_SUSPENDED,
            SESSION_REVOKED,
            LOGIN_PROVIDER_DELETED,
            CONSENT_WITHDRAWN,
            AI_CHOICE_NARROWED,
            RESEARCH_REMOVAL_OWED,
            RESEARCH_REMOVAL_RECORDED,
            RESEARCH_MAPPING_ERASED,
            RESEARCH_DATASET_RELEASED);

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

    /**
     * The ends of connections, without those that a later reconnect undid: the data of these is in use again, and its
     * date must not erase it. The restored connection then has the credential that ended, and the provider's next answer
     * ends it with a new date. A fact without a time cannot undo an end.
     */
    static List<Replay> connectionEnds(List<Replay> replays) {
        List<Replay> kept = of(replays, CONNECTION_KEPT);
        return of(replays, CONNECTION_REMOVED).stream()
                .filter(end -> kept.stream().noneMatch(reconnect -> undoes(reconnect, end)))
                .toList();
    }

    /** The reconnects that were the last change of their connection: a connection that ended again keeps that end. */
    static List<Replay> connectionsKept(List<Replay> replays) {
        List<Replay> ends = connectionEnds(replays);
        return of(replays, CONNECTION_KEPT).stream()
                .filter(reconnect -> ends.stream().noneMatch(end -> sameConnection(reconnect, end)))
                .toList();
    }

    private static boolean undoes(Replay reconnect, Replay end) {
        Instant ended = end.recordedAt();
        Instant returned = reconnect.recordedAt();
        return ended != null && returned != null && returned.isAfter(ended) && sameConnection(reconnect, end);
    }

    private static boolean sameConnection(Replay one, Replay other) {
        return id(one, "workspaceId") == id(other, "workspaceId")
                && id(one, "connectionId") == id(other, "connectionId");
    }

    static long id(Replay fact, String name) {
        return (Long) Objects.requireNonNull(fact.refs().get(name));
    }

    static String text(Replay fact, String name) {
        return (String) Objects.requireNonNull(fact.refs().get(name));
    }

    /** The Slack users that a withdrawal lists. A fact that an earlier release recorded names one. */
    static List<String> slackUserIds(Replay withdrawal) {
        if (withdrawal.refs().get("slackUserIds") instanceof List<?> listed)
            return listed.stream().map(String.class::cast).toList();
        return List.of(text(withdrawal, "slackUserId"));
    }

    static List<Long> connectionIds(Replay namespace) {
        return ((List<?>) Objects.requireNonNull(namespace.refs().get("connectionIds")))
                .stream().map(Long.class::cast).toList();
    }

    static Instant instant(Replay fact, String name) {
        return (Instant) Objects.requireNonNull(fact.refs().get(name));
    }

    static UUID uuid(Replay fact, String name) {
        return (UUID) Objects.requireNonNull(fact.refs().get(name));
    }

    static List<PersonDataRecovery.NativeIdentity> identities(Replay person) {
        return ((List<?>) Objects.requireNonNull(person.refs().get("identities")))
                .stream().map(PersonDataRecovery.NativeIdentity.class::cast).toList();
    }

    /** The identities of the person whom a fact about an account names. A fact of an earlier release names none. */
    static List<PersonDataRecovery.NativeIdentity> linkedIdentities(Replay fact) {
        return PrivacyJournalReferences.namesPerson(fact.kind(), fact.refs())
                        && fact.refs().get("identities") instanceof List<?> linked
                ? linked.stream()
                        .map(PersonDataRecovery.NativeIdentity.class::cast)
                        .toList()
                : List.of();
    }

    /** The accounts that a fact erases. */
    static Set<Long> erasedAccounts(List<Replay> replays) {
        return replays.stream()
                .filter(fact -> fact.kind() == PERSON_ERASED || fact.kind() == ACCOUNT_ERASED)
                .map(fact -> (Long) fact.refs().get("accountId"))
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The later choice of a person wins over an earlier one, so it is made first. */
    static List<Replay> aiChoicesNewestFirst(List<Replay> replays) {
        return of(replays, AI_CHOICE_NARROWED).stream()
                .sorted(Comparator.comparing((Replay fact) -> instant(fact, "decidedAt"))
                        .reversed())
                .toList();
    }

    static List<PersonDataRecovery.MessageDeletion> messageDeletions(List<Replay> replays) {
        return of(replays, ENTRY_DELETED).stream()
                .map(fact ->
                        new PersonDataRecovery.MessageDeletion(id(fact, "workspaceId"), uuid(fact, "entryId"), (Long)
                                fact.refs().get("beforeRevision")))
                .toList();
    }

    static List<PersonDataRecovery.ConversationDeletion> conversationDeletions(List<Replay> replays) {
        return of(replays, CONVERSATION_DELETED).stream()
                .map(fact -> new PersonDataRecovery.ConversationDeletion(
                        id(fact, "workspaceId"), id(fact, "accountId"), instant(fact, "through"), entryIds(fact)))
                .toList();
    }

    /** The entries that a conversation delete erased; null for a fact that names none. */
    private static @Nullable List<UUID> entryIds(PersonDataRecovery.Replay fact) {
        return fact.refs().get("entryIds") instanceof List<?> ids
                ? ids.stream().map(UUID.class::cast).toList()
                : null;
    }

    static Set<UUID> recordDeletions(List<Replay> replays) {
        Set<UUID> records = new LinkedHashSet<>();
        for (var fact : of(replays, RECORD_DELETED)) {
            records.add(uuid(fact, "recordId"));
            if (fact.refs().get("joinedIds") instanceof List<?> joined)
                joined.stream().map(UUID.class::cast).forEach(records::add);
        }
        return records;
    }
}
