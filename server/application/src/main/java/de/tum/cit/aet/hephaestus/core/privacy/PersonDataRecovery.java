package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.runtime.RuntimeRole;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

/**
 * Reapplies the privacy facts that a database restore undid, from the operator-held manifest (version 6). Facts replay
 * in {@link RecoveryOrder}: disconnects, then workspace purges, then erased documentation collections, deleted
 * conversation messages and records, withdrawn team work, removed teams and team members, erased Slack channels and
 * Slack messages changed in Slack, then people, and last account blocks, session revocations and consent
 * withdrawals. It runs only in a server with background work off, so no scheduled task, claimer or inbox subscriber
 * writes while it skips the purge's quiescence guards; the {@code erasure-recovery} profile turns background work
 * off, and startup stops if anything turns it on again.
 */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
final class PersonDataRecovery implements SmartLifecycle {
    private static final int MAX_MANIFEST_BYTES = 16 * 1024 * 1024;

    enum FailureReason {
        RUNTIME_ROLE,
        BACKGROUND_WORK,
        MANIFEST_PATH,
        MANIFEST_READ,
        MANIFEST_VERSION,
        MANIFEST_INVALID,
        IDENTITY_INVALID,
        JOURNAL_STEP_MISSING,
        ERASURE_INCOMPLETE
    }

    private static final Logger log = LoggerFactory.getLogger(PersonDataRecovery.class);
    private final PersonDataService service;
    private final PersonIdentityResolver resolver;
    private final ObjectMapper mapper;
    private final Environment environment;
    private final PersonDataRequestRepository requests;
    private final RecoverySteps steps;
    private final RecoveryJournal journal;
    private final String manifestPath;
    private boolean running;

    PersonDataRecovery(
            PersonDataService service,
            PersonIdentityResolver resolver,
            ObjectMapper mapper,
            Environment environment,
            PersonDataRequestRepository requests,
            RecoverySteps steps,
            RecoveryJournal journal,
            PersonDataRecoveryProperties properties) {
        this.service = service;
        this.resolver = resolver;
        this.mapper = mapper;
        this.environment = environment;
        this.requests = requests;
        this.steps = steps;
        this.journal = journal;
        this.manifestPath = properties.recoveryManifest();
    }

    /** A submitted team version that was withdrawn. */
    record TeamVersionWithdrawal(long workspaceId, UUID versionId) {}

    /** A person who left a workspace, which ends their team memberships there and deletes their notes on that work. */
    record WorkspaceDeparture(long workspaceId, long accountId) {}

    /** A project team that was removed. */
    record TeamRemoval(long workspaceId, UUID teamId) {}

    /** A person who was taken out of a project team. */
    record TeamMemberRemoval(long workspaceId, UUID teamId, long accountId) {}

    /** A conversation message that its developer deleted. */
    record MessageDeletion(long workspaceId, UUID entryId) {}

    record NativeIdentity(
            String providerType,
            String serverUrl,
            String subject,
            @Nullable String teamId) {}

    /** A validated fact that replays, with its references in the types that its step reads. */
    record Replay(
            UUID entryId,
            PrivacyJournalKind kind,
            Map<String, Object> refs,
            @Nullable Instant recordedAt) {}

    @Override
    @SuppressWarnings("PMD.PreserveStackTrace") // Parser errors can quote identities from the private manifest.
    public void start() {
        FailureReason reason = FailureReason.RUNTIME_ROLE;
        try {
            if (!RuntimeRole.enabled(environment).equals(List.of(RuntimeRole.SERVER)))
                throw new IllegalStateException();
            reason = FailureReason.BACKGROUND_WORK;
            if (!"false".equals(environment.getProperty(ConditionalOnBackgroundWork.PROPERTY)))
                throw new IllegalStateException();
            reason = FailureReason.MANIFEST_PATH;
            if (manifestPath.isBlank()) throw new IllegalStateException();
            reason = FailureReason.MANIFEST_READ;
            Path path = Path.of(manifestPath);
            long size = Files.size(path);
            reason = FailureReason.MANIFEST_INVALID;
            if (size > MAX_MANIFEST_BYTES) throw new IllegalStateException();
            JsonNode tree = mapper.readTree(Files.readAllBytes(path));
            // The version comes first: an earlier manifest has other fields, and it must not read as a broken one.
            reason = FailureReason.MANIFEST_VERSION;
            if (!tree.path("version").isIntegralNumber()
                    || tree.path("version").intValue() != PrivacyJournalManifest.VERSION) {
                throw new IllegalStateException();
            }
            reason = FailureReason.MANIFEST_INVALID;
            ObjectReader strict = mapper.reader()
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
            PrivacyJournalManifest manifest =
                    strict.forType(PrivacyJournalManifest.class).readValue(tree);
            Instant now = Instant.now();
            List<PrivacyJournalManifest.Fact> facts = Objects.requireNonNull(manifest.facts());
            if (Objects.requireNonNull(manifest.restorePoint()).isAfter(now)
                    || manifest.noLaterFacts() != facts.isEmpty()) {
                throw new IllegalStateException();
            }
            List<Replay> declared = new ArrayList<>();
            for (var fact : facts) declared.add(replay(fact, manifest.restorePoint(), strict, now));
            List<Replay> replays = journal.unapplied(declared);
            reason = FailureReason.JOURNAL_STEP_MISSING;
            if (replays.stream().anyMatch(replay -> !RecoveryOrder.STEPS.contains(replay.kind())))
                throw new IllegalStateException();
            // Validate every native identity before the first erasure changes a store.
            reason = FailureReason.IDENTITY_INVALID;
            List<Replay> people = RecoveryOrder.of(replays, PrivacyJournalKind.PERSON_ERASED);
            List<List<PersonIdentity>> identities = people.stream()
                    .map(person -> RecoveryOrder.identities(person).stream()
                            .map(this::resolve)
                            .toList())
                    .toList();
            reason = FailureReason.MANIFEST_INVALID;
            Long administrator = manifest.administratorAccountId();
            if (!people.isEmpty() && (administrator == null || administrator <= 0)) throw new IllegalStateException();
            reason = FailureReason.ERASURE_INCOMPLETE;
            steps.reapply(replays, manifest.restorePoint());
            for (int index = 0; index < people.size(); index++) {
                Map<String, Object> person = people.get(index).refs();
                reapplyErasure(
                        Objects.requireNonNull(administrator),
                        (Long) person.get("accountId"),
                        identities.get(index),
                        Boolean.TRUE.equals(person.get("externalCopiesRemoved")),
                        Boolean.TRUE.equals(person.get("externalCopiesUnconfirmed")));
            }
            steps.reapplyAccountFacts(replays, manifest.restorePoint());
            journal.recordReplayed(replays);
            running = true;
            log.atInfo()
                    .addKeyValue("event.name", "person_data.recovery.completed")
                    .addKeyValue("person_data.recovery.facts.declared", declared.size())
                    .addKeyValue("person_data.recovery.facts.replayed", replays.size())
                    .log("Erasure recovery completed");
        } catch (IOException | RuntimeException failure) {
            // Parser and provider exceptions can quote identifying input. Never attach their cause.
            log.atError()
                    .addKeyValue("event.name", "person_data.recovery.failed")
                    .addKeyValue("person_data.recovery.reason", reason)
                    .log("Erasure recovery blocked startup: {}", reason);
            throw new IllegalStateException("Erasure recovery is incomplete (" + reason
                    + "). Keep all other roles stopped and check the private manifest and erasure receipts.");
        }
    }

    /**
     * A hand fact without an entry ID takes a name from the recovery point, its recording time, its kind and its
     * references. A restart with the same manifest names the same fact. The same references after a later recovery
     * point name a new fact, such as a person removed from the same team again.
     */
    private Replay replay(PrivacyJournalManifest.Fact fact, Instant restorePoint, ObjectReader strict, Instant now) {
        Map<String, Object> refs = PrivacyJournalReferences.parse(Objects.requireNonNull(fact.refs()), strict);
        PrivacyJournalReferences.validate(Objects.requireNonNull(fact.kind()), refs);
        Instant recordedAt = fact.recordedAt();
        if ((recordedAt != null && recordedAt.isAfter(now))
                || refs.values().stream().anyMatch(value -> value instanceof Instant time && time.isAfter(now))) {
            throw new IllegalStateException();
        }
        UUID given = fact.entryId();
        UUID entryId = given != null
                ? given
                : UUID.nameUUIDFromBytes((restorePoint + " " + recordedAt + " " + fact.kind() + " "
                                + mapper.writeValueAsString(new TreeMap<>(refs)))
                        .getBytes(StandardCharsets.UTF_8));
        return new Replay(entryId, fact.kind(), refs, recordedAt);
    }

    /** Recovery uses the same frozen requests and receipts, including an interrupted request restored from WAL. */
    private void reapplyErasure(
            long administratorId,
            @Nullable Long accountId,
            List<PersonIdentity> identities,
            boolean externalCopiesRemoved,
            boolean externalCopiesUnconfirmed) {
        PersonScope person = resolver.resolve(accountId, identities);
        List<UUID> interrupted =
                requests.findInterruptedForPerson(person.accountId(), mapper.writeValueAsString(person.identities()));
        for (UUID id : interrupted) {
            service.requestErasure(id, administratorId, externalCopiesRemoved, externalCopiesUnconfirmed);
            service.runRecovery(id, externalCopiesRemoved || externalCopiesUnconfirmed);
            requireRecoveryComplete(id);
        }
        UUID id = service.preview(administratorId, accountId, identities)
                .request()
                .getId();
        service.requestErasure(id, administratorId, externalCopiesRemoved, externalCopiesUnconfirmed);
        service.runRecovery(id, externalCopiesRemoved || externalCopiesUnconfirmed);
        requireRecoveryComplete(id);
    }

    private void requireRecoveryComplete(UUID id) {
        var state = service.get(id).request().getState();
        if (state != PersonDataRequest.State.COMPLETE) {
            throw new IllegalStateException("Erasure recovery has an unfinished request");
        }
    }

    private PersonIdentity resolve(NativeIdentity identity) {
        boolean nativeSubject = switch (identity.providerType()) {
            case "GITHUB", "GITLAB" ->
                identity.teamId() == null && identity.subject().matches("[1-9][0-9]*");
            case "SLACK" ->
                identity.subject().matches("[UW][A-Z0-9]+")
                        && identity.teamId() != null
                        && identity.teamId().matches("T[A-Z0-9]+");
            case "OUTLINE" -> UUID.fromString(identity.subject()).toString().equals(identity.subject());
            // An OIDC subject is an opaque string that its issuer chose; it has no workspace key.
            case "OIDC" ->
                identity.teamId() == null
                        && !identity.subject().isBlank()
                        && identity.subject().length() <= 255;
            default -> false;
        };
        if (!nativeSubject) throw new IllegalArgumentException();
        var providers = resolver.providers().stream()
                .filter(provider -> provider.type().equals(identity.providerType())
                        && provider.serverUrl().equals(identity.serverUrl()))
                .toList();
        if (providers.size() != 1) throw new IllegalArgumentException();
        return new PersonIdentity(providers.getFirst().id(), identity.subject(), identity.teamId());
    }

    @Override
    public int getPhase() {
        return Integer.MIN_VALUE;
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
