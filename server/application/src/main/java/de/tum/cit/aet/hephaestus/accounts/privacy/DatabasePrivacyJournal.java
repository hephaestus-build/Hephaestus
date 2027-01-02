package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.privacy.ErasureJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.PrivacyJournalReply;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class DatabasePrivacyJournal implements PrivacyJournal {

    private static final Logger log = LoggerFactory.getLogger(DatabasePrivacyJournal.class);

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Optional<PersonIdentityResolver> resolver;
    private final PrivacyJournalShipping shipping;

    @Override
    public void record(PrivacyJournalKind kind, Map<String, Object> refs) {
        record(UUID.randomUUID(), kind, refs);
    }

    @Override
    public void record(UUID entryId, PrivacyJournalKind kind, Map<String, Object> refs) {
        record(entryId, kind, refs, true);
    }

    @Override
    public void recordDeferred(UUID entryId, PrivacyJournalKind kind, Map<String, Object> refs) {
        record(entryId, kind, refs, false);
    }

    private void record(UUID entryId, PrivacyJournalKind kind, Map<String, Object> refs, boolean replyWaits) {
        var recoveryRefs = recoveryReferences(kind, refs);
        if (PrivacyJournalReferences.namesPerson(kind, recoveryRefs)) nameIdentities(recoveryRefs);
        if (kind == PrivacyJournalKind.PERSON_ERASED) recoveryRefs.computeIfPresent("identities", this::dateLinks);
        PrivacyJournalReferences.validate(kind, recoveryRefs);
        var targetIds = PrivacyJournalReferences.logTargetIds(recoveryRefs);
        String recoveryReferences = mapper.writeValueAsString(recoveryRefs);
        var requestScope = ErasureJournal.ERASURE_REQUEST;
        @Nullable UUID erasureRequestId = requestScope.isBound() ? requestScope.get() : null;
        // The marks let a recovery move each ID sequence past the rows that existed when this fact was written, also
        // past the rows that no fact names.
        Map<String, Long> idMarks = JournalIdSequence.marks(jdbc);
        List<Instant> inserted = jdbc.query(
                """
                INSERT INTO privacy_journal(entry_id, kind, refs, id_marks, erasure_request_id, requires_shipping)
                VALUES (?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?)
                ON CONFLICT (entry_id) DO NOTHING
                RETURNING recorded_at
                """,
                (row, index) -> Objects.requireNonNull(row.getTimestamp(1)).toInstant(),
                entryId,
                kind.name(),
                recoveryReferences,
                mapper.writeValueAsString(idMarks),
                erasureRequestId,
                shipping.enabled());
        // A fact that recovery replayed keeps its entry ID as a shipped journal row. A writer that records the same
        // entry ID again finds that row, which is the fact: it logs no second event and waits for no second copy.
        if (inserted.isEmpty()) return;
        Instant recordedAt = inserted.getFirst();
        long organizationId = OrganizationJobs.requireCurrent().id();
        // The recording time orders a kind's facts in a recovery without the journal bucket. The event never carries
        // references: some name a person, and a log line would keep them after the erasure.
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "privacy.journal.recorded")
                .addKeyValue("privacy.journal.kind", kind)
                .addKeyValue("privacy.journal.organization.id", organizationId)
                .addKeyValue("privacy.journal.entry.id", entryId)
                .addKeyValue("privacy.journal.recorded.at", recordedAt)
                .addKeyValue("privacy.journal.target.ids", targetIds)
                .addKeyValue("privacy.journal.id.marks", idMarks)
                .log("Recorded a privacy fact"));
        if (replyWaits && shipping.enabled())
            TransactionCallbacks.afterCommit(() -> PrivacyJournalReply.committed(entryId));
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void confirmStored(UUID entryId) {
        shipping.confirm(entryId);
    }

    @Override
    public void confirmPending(PrivacyJournalKind kind, Map<String, Object> subject) {
        if (!PrivacyJournalReply.isBound()) return;
        var pending = jdbc.queryForList(
                """
                SELECT entry_id FROM privacy_journal
                WHERE shipped_at IS NULL AND (requires_shipping OR ?) AND kind = ? AND refs @> CAST(? AS jsonb)
                ORDER BY id
                """,
                UUID.class,
                shipping.enabled(),
                kind.name(),
                mapper.writeValueAsString(recoveryReferences(kind, subject)));
        if (!pending.isEmpty()) {
            TransactionCallbacks.afterCommit(() -> {
                for (var id : pending) PrivacyJournalReply.committed(Objects.requireNonNull(id));
            });
        }
    }

    @Override
    public boolean confirmIfRecorded(@Nullable UUID receipt, PrivacyJournalKind kind, Map<String, Object> subject) {
        var recorded = jdbc.query(
                """
                SELECT entry_id, shipped_at IS NULL AND (requires_shipping OR ?) AS pending
                FROM privacy_journal
                WHERE entry_id = COALESCE(?, entry_id) AND kind = ? AND refs @> CAST(? AS jsonb)
                ORDER BY id
                """,
                (row, index) ->
                        new ConfirmedFact(Objects.requireNonNull(row.getObject(1, UUID.class)), row.getBoolean(2)),
                shipping.enabled(),
                receipt,
                kind.name(),
                mapper.writeValueAsString(recoveryReferences(kind, subject)));
        for (var fact : recorded) {
            if (fact.pending()) TransactionCallbacks.afterCommit(() -> PrivacyJournalReply.committed(fact.id()));
        }
        return !recorded.isEmpty();
    }

    private record ConfirmedFact(UUID id, boolean pending) {}

    /** Every link of the account, a disconnected one too. An account without a link stays named by its ID alone. */
    private void nameIdentities(Map<String, Object> recovery) {
        var identities = jdbc.query(
                """
                SELECT p.type, p.id, i.provider_user_key, NULLIF(i.provider_team_id, ''), i.linked_at
                FROM identity i JOIN integration_server p ON p.id = i.server_id
                WHERE i.account_id = ? ORDER BY i.id
                """,
                (row, index) -> new PersonDataRecovery.NativeIdentity(
                        Objects.requireNonNull(row.getString(1)),
                        row.getLong(2),
                        Objects.requireNonNull(row.getString(3)),
                        row.getString(4),
                        Objects.requireNonNull(row.getTimestamp(5)).toInstant()),
                recovery.get("accountId"));
        if (!identities.isEmpty()) recovery.put("identities", identities);
    }

    /** The erasure deletes the links next, so its fact keeps their times. */
    private Object dateLinks(String name, Object identities) {
        if (!(identities instanceof List<?> listed) || listed.isEmpty() || resolver.isEmpty()) return identities;
        var providers = resolver.get().providers();
        return listed.stream()
                .map(entry -> entry instanceof PersonDataRecovery.NativeIdentity identity && identity.linkedAt() == null
                        ? identity.linkedAt(linkedAt(identity, providers))
                        : entry)
                .toList();
    }

    private @Nullable Instant linkedAt(
            PersonDataRecovery.NativeIdentity identity, List<PersonIdentityResolver.Provider> providers) {
        return providers.stream()
                .filter(provider ->
                        provider.type().equals(identity.providerType()) && provider.id() == identity.serverId())
                .flatMap(provider -> jdbc
                        .query(
                                """
                                SELECT linked_at FROM identity
                                WHERE server_id = ? AND provider_user_key = ? AND provider_team_id = COALESCE(?, '')
                                """,
                                (row, index) -> Objects.requireNonNull(row.getTimestamp(1))
                                        .toInstant(),
                                provider.id(),
                                identity.subject(),
                                identity.teamId())
                        .stream())
                .max(Comparator.naturalOrder())
                .orElse(null);
    }

    private Map<String, Object> recoveryReferences(PrivacyJournalKind kind, Map<String, Object> refs) {
        Map<String, Object> recovery = new HashMap<>(refs);
        recovery.replaceAll((name, value) -> switch (value) {
            case NativeId id -> id.value();
            case Enum<?> state -> state.name();
            case null, default -> value;
        });
        if ((kind == PrivacyJournalKind.PERSON_ERASED || kind == PrivacyJournalKind.SLACK_REPLIES_SETTLED)
                && recovery.get("identities") instanceof List<?> identities) {
            List<PersonIdentityResolver.Provider> providers = identities.isEmpty()
                    ? List.of()
                    : resolver.orElseThrow(
                                    () -> new IllegalStateException("Erasure identities require the server role"))
                            .providers();
            recovery.put(
                    "identities",
                    identities.stream()
                            .map(identity -> identity instanceof PersonIdentity nativeIdentity
                                    ? recoveryIdentity(nativeIdentity, providers)
                                    : identity)
                            .toList());
            if (kind == PrivacyJournalKind.PERSON_ERASED) recovery.putIfAbsent("externalCopiesRemoved", false);
        }
        return recovery;
    }

    private static PersonDataRecovery.NativeIdentity recoveryIdentity(
            PersonIdentity identity, List<PersonIdentityResolver.Provider> providers) {
        return providers.stream()
                .filter(provider -> provider.id() == identity.serverId())
                .findFirst()
                .map(provider -> new PersonDataRecovery.NativeIdentity(
                        provider.type(), provider.id(), identity.subject(), identity.teamId()))
                .orElseThrow(() -> new IllegalStateException("Recovery provider is missing"));
    }
}
