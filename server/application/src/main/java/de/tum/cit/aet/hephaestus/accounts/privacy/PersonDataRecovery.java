package de.tum.cit.aet.hephaestus.accounts.privacy;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestrictedRowRepair;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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
 * conversation messages and records, withdrawn team work, removed teams and team members, changed default project ends,
 * erased Slack channels and Slack messages changed in Slack, Slack participants who opted out, removed repositories and
 * ended memberships, then people, then erased workspace namespaces, then account blocks, session revocations, deleted
 * login providers and consent withdrawals, and last the research disclosure facts. It runs only in a server with
 * background work off, so no scheduled task, claimer or inbox subscriber writes while it skips the purge's quiescence
 * guards; the {@code erasure-recovery} profile turns background work off, and startup stops if anything turns it on
 * again.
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
        RESTORE_POINT_FORMAT,
        MANIFEST_INVALID,
        IDENTITY_INVALID,
        JOURNAL_STEP_MISSING,
        ID_SEQUENCES,
        ERASURE_INCOMPLETE
    }

    private static final Logger log = LoggerFactory.getLogger(PersonDataRecovery.class);
    private final PersonDataService service;
    private final PersonIdentityResolver resolver;
    private final ObjectMapper mapper;
    private final Environment environment;
    private final PersonDataRequestRepository requests;
    private final RecoverySteps steps;
    private final RecoveryWorkspaceSteps workspaceSteps;
    private final RecoveryResearchSteps researchSteps;
    private final RecoveryJournal journal;
    private final RestoredPersonErasures erasures;
    private final List<RestrictedRowRepair> repairs;
    private final String manifestPath;
    private boolean running;

    PersonDataRecovery(
            PersonDataService service,
            PersonIdentityResolver resolver,
            ObjectMapper mapper,
            Environment environment,
            PersonDataRequestRepository requests,
            RecoverySteps steps,
            RecoveryWorkspaceSteps workspaceSteps,
            RecoveryResearchSteps researchSteps,
            RecoveryJournal journal,
            RestoredPersonErasures erasures,
            List<RestrictedRowRepair> repairs,
            PersonDataRecoveryProperties properties) {
        this.service = service;
        this.resolver = resolver;
        this.mapper = mapper;
        this.environment = environment;
        this.requests = requests;
        this.steps = steps;
        this.workspaceSteps = workspaceSteps;
        this.researchSteps = researchSteps;
        this.journal = journal;
        this.erasures = erasures;
        this.repairs = List.copyOf(repairs);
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

    /**
     * A work end that was set, with the keep-until it shortened versions to, or cleared: both are then null. The team
     * is set for one team project's end, and null for the workspace's end.
     */
    record WorkEndChange(
            long workspaceId,
            @Nullable UUID teamId,
            @Nullable LocalDate endsOn,
            @Nullable Instant keepUntil) {}

    /** A whole message, or the revisions before a Slack edit. */
    record MessageDeletion(
            long workspaceId, UUID entryId, @Nullable Long beforeRevision) {}

    /**
     * A developer's whole conversation in a workspace that they deleted: the entries {@code entryIds} that the delete
     * erased, or without them every entry created at or before {@code through}.
     */
    record ConversationDeletion(
            long workspaceId,
            long accountId,
            Instant through,
            @Nullable List<UUID> entryIds) {}

    /**
     * @param linkedAt when the identity was linked, so that a later holder of a reused user ID is not taken for the
     *     person. It is absent for an identity that nobody linked, and in a fact of an earlier release.
     */
    record NativeIdentity(
            String providerType,
            String serverUrl,
            String subject,
            @Nullable String teamId,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            Instant linkedAt) {

        NativeIdentity(String providerType, String serverUrl, String subject, @Nullable String teamId) {
            this(providerType, serverUrl, subject, teamId, null);
        }

        NativeIdentity linkedAt(@Nullable Instant time) {
            return new NativeIdentity(providerType, serverUrl, subject, teamId, time);
        }

        /** The subject has the exact shape that its provider gives. Another one could name another person. */
        void requireExact() {
            boolean exact = switch (providerType) {
                case "GITHUB", "GITLAB" -> teamId == null && subject.matches("[1-9][0-9]*");
                case "SLACK" -> subject.matches("[UW][A-Z0-9]+") && teamId != null && teamId.matches("T[A-Z0-9]+");
                case "OUTLINE" -> UUID.fromString(subject).toString().equals(subject);
                default ->
                    ("OIDC".equals(providerType) || PersonSourceNamespace.memberOnly(providerType))
                            && teamId == null
                            && !subject.isBlank()
                            && subject.length() <= 255;
            };
            if (!exact) throw new IllegalArgumentException();
        }
    }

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
            // Jackson also reads epoch numbers and quoted decimal seconds, and both can round. PostgreSQL keeps
            // microseconds, so a finer point would no longer match the manifest after it is stored.
            reason = FailureReason.RESTORE_POINT_FORMAT;
            if (!tree.path("restorePoint").isString()) throw new IllegalStateException();
            Instant point = Instant.parse(tree.path("restorePoint").stringValue());
            if (!point.truncatedTo(ChronoUnit.MICROS).equals(point)) throw new IllegalStateException();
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
            Map<JournalIdSequence, Long> idMarks = new EnumMap<>(JournalIdSequence.class);
            for (var fact : facts) {
                declared.add(replay(fact, manifest.restorePoint(), strict, now));
                JournalIdSequence.merge(idMarks, fact.idMarks());
            }
            List<Replay> replays = journal.unapplied(declared);
            reason = FailureReason.JOURNAL_STEP_MISSING;
            if (replays.stream().anyMatch(replay -> !RecoveryOrder.STEPS.contains(replay.kind())))
                throw new IllegalStateException();
            // Validate every native identity before the first erasure changes a store.
            reason = FailureReason.IDENTITY_INVALID;
            var skippedIdentities = new AtomicInteger();
            var settled = settledReplies(replays);
            List<PersonIdentity> restrictOnly = new ArrayList<>();
            List<Subject> subjects = subjects(replays, skippedIdentities, restrictOnly);
            var reach = steps.reach(replays);
            reason = FailureReason.MANIFEST_INVALID;
            Long administrator = manifest.administratorAccountId();
            if (subjects.stream().anyMatch(Subject::needsAdministrator)
                    && (administrator == null || administrator <= 0)) throw new IllegalStateException();
            reason = FailureReason.ID_SEQUENCES;
            journal.reserveIds(declared, idMarks);
            reason = FailureReason.ERASURE_INCOMPLETE;
            List<Replay> departures = reach.forEachAccount(replays);
            steps.reapply(departures, manifest.restorePoint());
            int skippedStops = workspaceSteps.reapply(departures, manifest.restorePoint());
            erasures.restrict(restrictOnly);
            Erasures people = reapplyPeople(subjects, administrator, manifest.restorePoint(), settled);
            workspaceSteps.reapplyNamespaces(replays);
            steps.reapplyAccountFacts(replays, manifest.restorePoint(), reach);
            int releasesWithoutDisclosure =
                    researchSteps.reapply(replays, manifest.restorePoint()).size();
            // A restore can hold data that a sync stored again for an erased identity after its erasure; nothing reads
            // it before every repair removed it (#6185). A repair leaves rows that an incomplete erasure counts.
            int reerased = 0;
            for (var repair : repairs) reerased += repair.repairAll();
            journal.recordReplayed(replays, manifest.restorePoint());
            running = true;
            boolean signInAvailable = steps.hasSignInProvider();
            log.atInfo()
                    .addKeyValue("event.name", "person_data.recovery.completed")
                    .addKeyValue("person_data.recovery.facts.declared", declared.size())
                    .addKeyValue("person_data.recovery.facts.replayed", replays.size())
                    .addKeyValue(
                            "person_data.recovery.erasures.waiting_for_administrator",
                            people.waitingForAdministrator().size())
                    .addKeyValue(
                            "person_data.recovery.erasures.waiting_for_removal",
                            people.waitingForRemoval().size())
                    .addKeyValue(
                            "person_data.recovery.erasures.unfinished",
                            people.unfinished().size())
                    .addKeyValue("person_data.recovery.identities.skipped", skippedIdentities.get())
                    // A fact about an account did not reach these, so an operator checks the person by hand.
                    .addKeyValue("person_data.recovery.identities.not_reached", reach.notReached())
                    .addKeyValue("person_data.recovery.identities.reerased", reerased)
                    .addKeyValue("person_data.recovery.releases.without_disclosure", releasesWithoutDisclosure)
                    // A stop that a fact of an earlier release cannot restore: an operator stops the project by hand.
                    .addKeyValue("person_data.recovery.repository_stops.skipped", skippedStops)
                    .addKeyValue("person_data.recovery.login_provider.available", signInAvailable)
                    // An operator reads the status first: a release that the restore cannot reapply needs a person.
                    .addKeyValue(
                            "person_data.recovery.status",
                            releasesWithoutDisclosure > 0 ? "COMPLETED_WITH_UNKNOWN_RELEASES" : "COMPLETED")
                    .log("Erasure recovery completed");
            if (!signInAvailable) {
                log.atWarn()
                        .addKeyValue("event.name", "person_data.recovery.no_login_provider")
                        .log(
                                "No enabled login provider is left, so nobody can sign in. Configure a login provider before"
                                        + " you open the instance.");
            }
        } catch (IOException | RuntimeException failure) {
            // Parser and provider exceptions can quote identifying input. Never attach their cause.
            log.atError()
                    .addKeyValue("event.name", "person_data.recovery.failed")
                    .addKeyValue("person_data.recovery.reason", reason)
                    .log("Erasure recovery blocked startup: {}", reason);
            String advice = reason == FailureReason.RESTORE_POINT_FORMAT
                    ? "Give restorePoint as an ISO 8601 time, to the microsecond at most."
                    : "Check the private manifest and erasure receipts.";
            throw new IllegalStateException(
                    "Erasure recovery is incomplete (" + reason + "). Keep all other roles stopped. " + advice);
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
        // The last end of a workspace or a team project wins, so its facts need the order that the journal recorded.
        if ((recordedAt == null && fact.kind() == PrivacyJournalKind.TEAM_WORK_END_CHANGED)
                || (recordedAt != null && recordedAt.isAfter(now))
                || PrivacyJournalReferences.hasFutureEvent(fact.kind(), refs, now)) {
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

    /**
     * One erased person: the facts that name the same account merge, with the strongest resolution of their external
     * copies. A fact without an account is its own person.
     */
    private record Subject(
            @Nullable Long accountId,
            List<PersonIdentity> identities,
            boolean externalCopiesRemoved,
            boolean externalCopiesUnconfirmed) {

        /** An account erasure needs no administrator unless a fact resolved its external copies, as on main. */
        boolean needsAdministrator() {
            return accountId == null || externalCopiesRemoved || externalCopiesUnconfirmed;
        }
    }

    /**
     * The replies that a settled fact names, by digest (#5979): each one is gone, or an administrator resolved it, in the
     * restored timeline. A settled fact adds no person and no administrator. It covers exactly the replies it names, so
     * a reply that the restore holds and the original erasure never froze waits for an administrator.
     */
    private static Set<String> settledReplies(List<Replay> replays) {
        Set<String> digests = new HashSet<>();
        for (var fact : RecoveryOrder.of(replays, PrivacyJournalKind.SLACK_REPLIES_SETTLED))
            for (var digest : (List<?>) Objects.requireNonNull(fact.refs().get("replyDigests")))
                digests.add((String) digest);
        return Set.copyOf(digests);
    }

    private List<Subject> subjects(
            List<Replay> replays, AtomicInteger skippedIdentities, List<PersonIdentity> restrictOnly) {
        Map<Long, Subject> accounts = new LinkedHashMap<>();
        List<Subject> subjects = new ArrayList<>();
        for (var fact : replays) {
            if (fact.kind() != PrivacyJournalKind.PERSON_ERASED && fact.kind() != PrivacyJournalKind.ACCOUNT_ERASED)
                continue;
            List<PersonIdentity> identities = new ArrayList<>();
            Long accountId = (Long) fact.refs().get("accountId");
            boolean removed = Boolean.TRUE.equals(fact.refs().get("externalCopiesRemoved"));
            boolean unconfirmed = !removed && Boolean.TRUE.equals(fact.refs().get("externalCopiesUnconfirmed"));
            if (fact.kind() == PrivacyJournalKind.PERSON_ERASED) {
                for (var identity : RecoveryOrder.identities(fact)) {
                    @Nullable PersonIdentity resolved = resolve(identity);
                    if (resolved != null) {
                        identities.add(resolved);
                        continue;
                    }
                    var elsewhere = erasures.unfinishedAtKnownAddresses(
                            identity.providerType(), identity.subject(), identity.teamId(), accountId);
                    if (elsewhere.isEmpty()) skippedIdentities.incrementAndGet();
                    for (var known : elsewhere) {
                        // Nothing to erase needs no administrator, only the restriction that the fact stands for.
                        if (!erasures.holdsRowsOf(known)) restrictOnly.add(known);
                        // One subject for each address: two accounts that no one signed in to can link the person.
                        else subjects.add(new Subject(null, List.of(known), removed, unconfirmed));
                    }
                }
            }
            if (accountId == null) {
                if (!identities.isEmpty()) subjects.add(new Subject(null, identities, removed, unconfirmed));
                continue;
            }
            accounts.merge(accountId, new Subject(accountId, identities, removed, unconfirmed), (earlier, later) -> {
                List<PersonIdentity> union = new ArrayList<>(earlier.identities());
                for (var identity : later.identities()) if (!union.contains(identity)) union.add(identity);
                boolean anyRemoved = earlier.externalCopiesRemoved() || later.externalCopiesRemoved();
                return new Subject(
                        accountId,
                        union,
                        anyRemoved,
                        !anyRemoved && (earlier.externalCopiesUnconfirmed() || later.externalCopiesUnconfirmed()));
            });
        }
        // Progress comes only from requests, found by the person: never from an account's status, its identity rows or
        // a request's age, which an erasure changes store by store. Every restored account goes through admission,
        // which
        // returns its unfinished request, or none for a finished erasure. An identity that the restored account does
        // not
        // link would get no hold there. It is done only when its restriction's owner finished, or is this account's own
        // request; otherwise it goes to the administrator path, which resumes its own request.
        List<Subject> people = new ArrayList<>();
        for (var account : accounts.values()) {
            long accountId = Objects.requireNonNull(account.accountId());
            List<PersonIdentity> unlinked = new ArrayList<>(account.identities());
            if (erasures.accountExists(accountId)) {
                unlinked.removeAll(resolver.resolve(accountId, List.of()).identities());
                people.add(new Subject(
                        accountId, List.of(), account.externalCopiesRemoved(), account.externalCopiesUnconfirmed()));
            }
            unlinked.removeIf(identity -> erasures.identityDone(identity, accountId));
            // The person can have linked an identity after the backup, which then holds it under an account that nobody
            // signed in to. That account is theirs and is erased too, if it holds nobody else's identity. An identity
            // that any other restored account links names a different person: the administrator path would erase that
            // account. The resolver also sees equivalent providers and links that were disabled. Stop before any step,
            // as main does on the conflict.
            Set<Long> unclaimed = new LinkedHashSet<>();
            for (var identity : List.copyOf(unlinked)) {
                @Nullable Long owner = resolver.accountFor(identity).orElse(null);
                if (owner == null) owner = erasures.erasingAccount(identity, account.identities());
                else if (owner != accountId && !erasures.isUnclaimedAccountOf(owner, account.identities()))
                    throw new IllegalArgumentException();
                if (owner == null || owner == accountId) continue;
                unclaimed.add(owner);
                unlinked.remove(identity);
            }
            for (long owner : unclaimed)
                people.add(new Subject(
                        owner, List.of(), account.externalCopiesRemoved(), account.externalCopiesUnconfirmed()));
            if (!unlinked.isEmpty())
                people.add(new Subject(
                        null, unlinked, account.externalCopiesRemoved(), account.externalCopiesUnconfirmed()));
        }
        people.addAll(subjects);
        return people;
    }

    /**
     * The requests that recovery left with their hold. Two facts can name one person, so the sets count each request
     * once.
     */
    private record Erasures(Set<UUID> waitingForAdministrator, Set<UUID> waitingForRemoval, Set<UUID> unfinished) {
        static final Erasures NONE = new Erasures(Set.of(), Set.of(), Set.of());

        Erasures plus(Erasures other) {
            return new Erasures(
                    union(waitingForAdministrator, other.waitingForAdministrator),
                    union(waitingForRemoval, other.waitingForRemoval),
                    union(unfinished, other.unfinished));
        }

        /** Whether the request still holds the person's identities after recovery, so no second request takes them. */
        boolean waiting() {
            return !waitingForAdministrator.isEmpty() || !waitingForRemoval.isEmpty();
        }

        private static Set<UUID> union(Set<UUID> one, Set<UUID> other) {
            Set<UUID> both = new HashSet<>(one);
            both.addAll(other);
            return Set.copyOf(both);
        }
    }

    /**
     * Finishes each erasure that the restored database left unfinished, then erases each person again, before the first
     * read: the admission hold restricts the person's processing, not every read of their data. An erasure that waits
     * for an administrator to remove a delivered copy, or for the mentor's retract of a post, does not stop startup, and
     * keeps its hold. A restored erasure that
     * no fact names and that still does not finish is counted and keeps its hold too.
     */
    private Erasures reapplyPeople(
            List<Subject> subjects, @Nullable Long administrator, Instant restorePoint, Set<String> settled) {
        var outcome = Erasures.NONE;
        // No fact names these. One that still does not finish keeps its hold, as on main, and an administrator resolves
        // it on the person data requests page: stopping every start on it would leave no way out.
        for (UUID id : erasures.unfinished(restorePoint)) {
            erasures.resume(id);
            // Its admission predates the recovery point, so only its settled fact can replay.
            outcome = outcome.plus(finish(id, false, false, settled));
        }
        for (var subject : subjects) {
            Long accountId = subject.accountId();
            boolean resolution = subject.externalCopiesRemoved() || subject.externalCopiesUnconfirmed();
            if (accountId == null) {
                outcome = outcome.plus(reapplyErasure(
                        Objects.requireNonNull(administrator),
                        subject.identities(),
                        subject.externalCopiesRemoved(),
                        subject.externalCopiesUnconfirmed(),
                        settled));
                continue;
            }
            // Null when the erasure finished, also in an earlier start of this recovery, or the restore lacks the
            // account.
            @Nullable UUID id = erasures.admitAccount(accountId);
            if (id == null) continue;
            if (subject.externalCopiesRemoved() || subject.externalCopiesUnconfirmed()) {
                var request = service.get(id).request();
                // The facts carry the administrator's resolution of the delivered copies, as the resumption on main
                // did. It also covers a copy that recovery's rebuild found, although no list may have shown that copy:
                // the fact can come from the admission, and it does not say which copies the administrator saw.
                if (request.getState() == PersonDataRequest.State.FAILED
                        && RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR.equals(request.getFailureCode()))
                    resumeInRecovery(
                            id,
                            Objects.requireNonNull(administrator),
                            subject.externalCopiesRemoved(),
                            subject.externalCopiesUnconfirmed());
            }
            outcome = outcome.plus(finish(id, true, resolution, settled));
        }
        return outcome;
    }

    /**
     * @param named whether a replayed fact names the person: then an erasure that does not finish stops startup, as on
     *     main
     * @param resolution whether a replayed fact resolved the person's copies, which covers a reply whose delete failed
     * @param settled the digests of the replies that replayed settled facts name, which cover only those replies. Without
     *     evidence, a reply that is not gone waits for an administrator, and startup goes on.
     */
    private Erasures finish(UUID id, boolean named, boolean resolution, Set<String> settled) {
        service.runRecovery(id, new PersonDataReplyDeletions.Evidence(resolution, settled));
        var request = service.get(id).request();
        if (request.getState() == PersonDataRequest.State.COMPLETE) return Erasures.NONE;
        if (request.getState() == PersonDataRequest.State.FAILED
                && RestoredPersonErasures.WAITING_FOR_ADMINISTRATOR.equals(request.getFailureCode()))
            return new Erasures(Set.of(id), Set.of(), Set.of());
        // The mentor's retract of a post runs only after start, as an action that recovery kept. The erasure keeps its
        // hold and finishes once the retract ends. A failed pass clears the wait, so a retry code of an earlier pass
        // does not stop a request that waits now.
        if (request.getState() == PersonDataRequest.State.ERASING
                && request.getWaitingFor() == PersonDataRequest.WaitingFor.MENTOR_RETRACT)
            return new Erasures(Set.of(), Set.of(id), Set.of());
        // A temporary store failure or a lock timeout leaves a request erasing, and a restart finishes it.
        if (named) throw new IllegalStateException("Erasure recovery has an unfinished request");
        return new Erasures(Set.of(), Set.of(), Set.of(id));
    }

    /**
     * Recovery uses the same frozen requests and receipts, including an interrupted request restored from WAL. A request
     * that waits for an administrator or for a removal keeps the identities it holds, so no second request starts for them. It can hold
     * fewer than the fact names, for example after a second erasure added an identity: a new request erases the rest.
     */
    private Erasures reapplyErasure(
            long administratorId,
            List<PersonIdentity> identities,
            boolean externalCopiesRemoved,
            boolean externalCopiesUnconfirmed,
            Set<String> settled) {
        boolean resolution = externalCopiesRemoved || externalCopiesUnconfirmed;
        PersonScope person = resolver.resolve(null, identities);
        List<UUID> interrupted =
                requests.findInterruptedForPerson(null, mapper.writeValueAsString(person.identities()));
        var outcome = Erasures.NONE;
        Set<PersonIdentity> held = new HashSet<>();
        for (UUID id : interrupted) {
            // A replayed resolution covers a copy that recovery's rebuild found, as in reapplyPeople.
            resumeInRecovery(id, administratorId, externalCopiesRemoved, externalCopiesUnconfirmed);
            var finished = finish(id, true, resolution, settled);
            if (finished.waiting()) held.addAll(scope(id).identities());
            outcome = outcome.plus(finished);
        }
        List<PersonIdentity> rest =
                identities.stream().filter(identity -> !held.contains(identity)).toList();
        if (rest.isEmpty()) return outcome;
        UUID id = service.preview(administratorId, null, rest).request().getId();
        resumeInRecovery(id, administratorId, externalCopiesRemoved, externalCopiesUnconfirmed);
        return outcome.plus(finish(id, true, resolution, settled));
    }

    /**
     * Starts or resumes a replayed erasure with the administrator's replayed resolution. A copy whose provider write is
     * unresolved leaves the erasure admitted and waiting for an administrator with its hold: only a running server can
     * check the copy's delivery, so it does not stop startup.
     */
    private void resumeInRecovery(
            UUID id, long administratorId, boolean externalCopiesRemoved, boolean externalCopiesUnconfirmed) {
        try {
            service.requestErasureInRecovery(id, administratorId, externalCopiesRemoved, externalCopiesUnconfirmed);
        } catch (PersonDataCopyUnresolved unresolved) {
            // The request records the wait, and finish counts it as waiting for an administrator.
        }
    }

    private PersonScope scope(UUID request) {
        return mapper.readValue(
                Objects.requireNonNull(service.get(request).request().getScopeJson()), PersonScope.class);
    }

    /** Null for an identity of an address that the restored inventory lacks. */
    private @Nullable PersonIdentity resolve(NativeIdentity identity) {
        identity.requireExact();
        var providers = resolver.providers().stream()
                .filter(provider -> provider.type().equals(identity.providerType())
                        && provider.serverUrl().equals(identity.serverUrl()))
                .toList();
        if (providers.isEmpty()) return null;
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
