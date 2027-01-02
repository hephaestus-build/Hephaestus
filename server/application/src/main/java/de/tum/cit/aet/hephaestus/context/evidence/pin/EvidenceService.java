package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.CaseEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions;
import de.tum.cit.aet.hephaestus.context.evidence.StrictJson;
import de.tum.cit.aet.hephaestus.context.evidence.UnreadEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import de.tum.cit.aet.hephaestus.context.evidence.pin.StoredReceipts.Purpose;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnServerRole
class EvidenceService implements ReadVersions, PinnedEvidence, CaseEvidence, UnreadEvidence {
    static final JsonMapper JSON = StrictJson.configure(JsonMapper.builder()).build();
    private final @Nullable SourceOperations sources;
    private final ArtifactIndex index;
    private final @Nullable EvidenceObjects objects;
    private final PersonDataCopyFence fence;
    private final Clock clock;
    private final WorkTools tools;

    EvidenceService(
            @Nullable SourceOperations sources,
            ArtifactIndex index,
            @Nullable EvidenceObjects objects,
            PersonDataCopyFence fence,
            Clock clock,
            WorkTools tools) {
        this.sources = sources;
        this.index = index;
        this.objects = objects;
        this.fence = fence;
        this.clock = clock;
        this.tools = tools;
    }

    record Manifest(UUID nonce, SourceOperations.Snapshot snapshot) {}

    @Override
    public boolean permitsCase(PinnedSources.Access access, UUID id, JsonNode pin) {
        return access.ownerKind().equals("case")
                && access.ownerId().equals(id.toString())
                && access.accountId() > 0
                && access.audience().equals("OPERATIONAL")
                && access.savedCase() == null
                && heldPin(access, id, pin).isPresent();
    }

    @Override
    public JsonNode readCase(PinnedSources.Access access, UUID id, JsonNode pin, JsonNode query) {
        if (!access.ownerKind().equals("case")
                || !access.ownerId().equals(id.toString())
                || access.accountId() <= 0
                || !access.audience().equals("OPERATIONAL")) throw new SecurityException();
        return use(
                access,
                EvidenceKeys.authority(access, id),
                EvidenceKeys.request(id, Long.parseLong(EvidenceQuery.text(pin, "work"))),
                pin,
                work -> PartReceipt.answer(
                        work, query, read(access, id, work, query).result()));
    }

    @Override
    public void commitCase(long workspaceId, UUID id) {
        index.commitCase(workspaceId, id);
    }

    @Override
    public JsonNode saveCase(PinnedSources.Access access, UUID id, long itemId, String revision) {
        if (!access.ownerKind().equals("case")
                || !access.ownerId().equals(id.toString())
                || access.accountId() <= 0
                || !access.audience().equals("OPERATIONAL")
                || itemId <= 0
                || revision.isBlank()
                || revision.length() > 1024) throw new SecurityException();
        var pin = capture(
                access,
                EvidenceKeys.request(id, itemId),
                Long.toString(itemId),
                EvidenceKeys.authority(access, id),
                revision,
                true);
        tools.saveCase(access, id, itemId, new ItemVersion(revision, null));
        index.addPeopleOf(
                access.workspaceId(),
                UUID.fromString(pin.at("/manifest/id").asString()),
                index.opened(access.workspaceId(), "SAVING", id));
        return pin;
    }

    @Override
    public JsonNode pin(PinnedSources.Access access, UUID reviewId, long itemId, String revision) {
        if (!access.ownerKind().equals("review")
                || !access.ownerId().equals(reviewId.toString())
                || !Set.of("BOARD", "PERSONAL", "OPERATIONAL").contains(access.audience())
                || itemId <= 0
                || revision.isBlank()
                || revision.length() > 1024) throw new SecurityException();
        return capture(
                access,
                EvidenceKeys.request(reviewId, itemId),
                Long.toString(itemId),
                EvidenceKeys.authority(access, reviewId),
                revision,
                false);
    }

    private JsonNode capture(
            PinnedSources.Access access, String key, String work, String authority, String revision, boolean saved) {
        long workspace = access.workspaceId();
        String input = new CanonicalDigest()
                .add(key)
                .add(authority)
                .add(work)
                .add(revision)
                .hex();
        try (var _ = fence.capture()) {
            var existing = index.find(workspace, key);
            if (existing.isPresent()) {
                var row = existing.orElseThrow();
                var metadata = row.metadata();
                if (metadata == null || !metadata.authority().equals(authority)) throw new SecurityException();
                if (!input.equals(metadata.requestDigest()))
                    throw new IllegalStateException("Conflicting capture request");
                // The first object goes to the bucket last. A lost PUT response can leave the entire capture there.
                boolean pending = row.state().equals("pending");
                if (pending) {
                    check(access, metadata);
                    var version = storage()
                            .recover(workspace, row.id())
                            .orElseThrow(() -> new IllegalStateException("Capture pending"));
                    row = new ArtifactIndex.Stored(row.id(), row.expiresAt(), "ready", version, metadata, false);
                }
                open(access, authority, key, metadata.pin(), row);
                check(access, metadata);
                if (pending && !index.publish(workspace, row.id(), Objects.requireNonNull(row.version())))
                    throw new SecurityException();
                retain(access, row.id(), authority);
                return metadata.pin();
            }
            var snapshot = (saved
                            ? operations().captureCase(access.authority(), work, revision)
                            : operations().capture(access.authority(), work, revision))
                    .orElseThrow(SecurityException::new);
            SnapshotCheck.require(snapshot, access);
            if (!revision.equals(snapshot.revision()) || !clock.instant().isBefore(snapshot.expiresAt()))
                throw new SecurityException();
            UUID id = UUID.randomUUID();
            String body = JSON.writeValueAsString(new Manifest(UUID.randomUUID(), snapshot));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            var pin = JSON.createObjectNode()
                    .put("work", work)
                    .put("revision", snapshot.revision())
                    .put("asOf", snapshot.asOf().toString());
            pin.putObject("manifest").put("id", id.toString()).put("digest", CanonicalDigest.sha256Hex(body));
            var accounts = new HashSet<>(snapshot.accounts());
            if (access.accountId() > 0) accounts.add(access.accountId());
            var metadata = new ArtifactIndex.Metadata(
                    input,
                    authority,
                    pin,
                    Math.min(bytes.length, ObjectKey.CAPACITY),
                    accounts.stream().sorted().toList(),
                    snapshot.dependencies(),
                    access.ownerKind().equals("review") ? UUID.fromString(access.ownerId()) : null);
            var store = storage();
            check(access, metadata);
            // Reserve the random address before PUT, so a lost response leaves a discoverable copy.
            if (!index.begin(workspace, key, id, null, metadata)) throw new IllegalStateException("Capture pending");
            // The first object becomes ready last. A reader never sees a copy whose other objects are missing.
            for (int at = ObjectKey.CAPACITY, part = 2; at < bytes.length; at += metadata.bytes(), part++)
                putPart(
                        workspace,
                        EvidenceKeys.part(key, part),
                        metadata,
                        Arrays.copyOfRange(bytes, at, Math.min(bytes.length, at + metadata.bytes())));
            String version = metadata.key().put(store, workspace, id, Arrays.copyOf(bytes, metadata.bytes()));
            check(access, metadata);
            if (!index.publish(workspace, id, version)) throw new SecurityException();
            retain(access, id, authority);
            return pin;
        }
    }

    private void retain(PinnedSources.Access access, UUID manifest, String authority) {
        String kind = access.ownerKind().equals("case") ? "SAVING" : "TRACE";
        index.retainCapture(access.workspaceId(), manifest, kind, UUID.fromString(access.ownerId()), authority);
    }

    /** Each object has its own row with the same people and sources, so an erasure finds all of them. */
    private void putPart(long workspace, String key, ArtifactIndex.Metadata capture, byte[] bytes) {
        var id = UUID.randomUUID();
        var metadata = new ArtifactIndex.Metadata(
                capture.requestDigest(),
                capture.authority(),
                capture.pin(),
                bytes.length,
                capture.accounts(),
                capture.dependencies(),
                capture.reviewId());
        if (!index.begin(workspace, key, id, null, metadata)) throw new IllegalStateException("Capture pending");
        if (!index.publish(workspace, id, metadata.key().put(storage(), workspace, id, bytes)))
            throw new SecurityException();
    }

    /** A first object that is full can have more after it. The digest of the pin covers all of them. */
    byte[] bytes(long workspace, String key, ArtifactIndex.Stored first) {
        var all = new ByteArrayOutputStream();
        var row = Optional.of(first);
        for (int part = 2; row.isPresent(); part++) {
            var metadata = row.get().metadata();
            var version = row.get().version();
            if (metadata == null
                    || version == null
                    || !row.get().state().equals("ready")
                    || row.get().expired(clock.instant())) throw new SecurityException();
            all.writeBytes(metadata.key().get(storage(), workspace, row.get().id(), version, metadata.bytes()));
            row = metadata.bytes() < ObjectKey.CAPACITY
                    ? Optional.empty()
                    : index.find(workspace, EvidenceKeys.part(key, part));
        }
        return all.toByteArray();
    }

    @Override
    public JsonNode read(
            PinnedSources.Access access, UUID reviewId, UUID runId, String operation, JsonNode pin, JsonNode input) {
        var query = PartReceipt.query(operation, input);
        return use(access, reviewId, runId, pin, work -> {
            var receipts = new StoredReceipts(access, work, index, storage(), clock);
            try {
                var answer = read(access, access.evidenceOwner(reviewId), work, query);
                return receipts.keep(reviewId, query, answer);
            } catch (IllegalStateException | SecurityException unavailable) {
                return receipts.unavailable(query);
            }
        });
    }

    private WorkTools.Answer read(PinnedSources.Access access, UUID cause, PinnedRead work, JsonNode query) {
        if (!PartReceipt.accepts(query) || !(query instanceof ObjectNode request)) throw EvidenceQuery.invalid();
        var operation = EvidenceQuery.text(request, "op");
        var input = request.deepCopy();
        input.remove("op");
        return access.audience().equals("BOARD")
                ? SubmittedBoard.open(access, work, operation, input)
                : tools.pinned(
                        access,
                        cause,
                        Long.parseLong(EvidenceQuery.text(work.pin(), "work")),
                        new ItemVersion(work.snapshot().revision(), null),
                        operation,
                        input);
    }

    @Override
    public List<SourceOperations.Unread> unread(
            PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin, String scope) {
        return use(
                access,
                reviewId,
                runId,
                pin,
                work -> work.snapshot().sections().stream()
                        .filter(section -> section.scope().equals(scope))
                        .flatMap(section -> section.unread().stream())
                        .toList());
    }

    @Override
    public Optional<VerifiedResult> verifiedResult(
            PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode result) {
        return use(access, reviewId, runId, result.path("pin"), work -> {
            var stored = new StoredReceipts(access, work, index, storage(), clock);
            return new ResultProof(new EvidenceCoverage(work, (query, id) -> stored.get(query, id, new HashSet<>())))
                    .of(result);
        });
    }

    @Override
    public Optional<Verified> verified(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode closure) {
        if (!runId.toString().equals(closure.path("run").asString(""))
                || !reviewId.toString().equals(closure.path("review").asString(""))) return Optional.empty();
        return use(access, reviewId, runId, closure.path("pin"), work -> {
            var receipts = new HashSet<UUID>();
            var stored = new StoredReceipts(access, work, index, storage(), clock);
            var coverage = new EvidenceCoverage(work, (query, id) -> stored.get(query, id, receipts));
            return coverage.verifies(closure)
                    ? Optional.of(new Verified(
                            coverage.cited(),
                            work.snapshot().sections(),
                            coverage.findings(),
                            new Reads(receipts, coverage.opened())))
                    : Optional.empty();
        });
    }

    @Override
    public void keepCheck(long workspaceId, UUID review, UUID check, Set<UUID> receipts) {
        index.keepCheck(workspaceId, review, check, receipts);
    }

    @Override
    public Map<UUID, Instant> times(long workspaceId, Collection<UUID> checks) {
        return index.times(workspaceId, checks);
    }

    private record Comparison(State state, Set<SourceKind> sources, List<UUID> receipts) {}

    private static final Comparison WITHDRAWN = new Comparison(State.WITHDRAWN, Set.of(), List.of());
    private static final ScopedValue<Map<Check, Comparison>> PREPARED = ScopedValue.newInstance();

    @Override
    public ScopedValue.Carrier prepare(Collection<Check> checks) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new EvidenceUnavailable();
        var prepared = new HashMap<Check, Comparison>();
        for (var check : checks) prepared.computeIfAbsent(check, key -> compareNow(key, Purpose.DELIVERY));
        return ScopedValue.where(PREPARED, Map.copyOf(prepared));
    }

    @Override
    public ScopedValue.Carrier prepareAdmission(Check check, Set<UUID> receipts) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new EvidenceUnavailable();
        var result = compareNow(check, receipts.stream().sorted().toList(), Purpose.ADMISSION, Set.of());
        return ScopedValue.where(PREPARED, Map.of(check, result));
    }

    private List<UUID> receipts(Check check) {
        return index.receipts(check.access().workspaceId(), check.id()).stream()
                .sorted()
                .toList();
    }

    private Comparison compareNow(Check check, Purpose purpose) {
        return compareNow(check, receipts(check), purpose, Set.of());
    }

    private Comparison compareNow(Check check, List<UUID> ids, Purpose purpose, Set<SourceKind> requested) {
        var access = check.access();
        if (access.savedCase() != null || access.audience().equals("BOARD"))
            return new Comparison(State.SAME, Set.of(), List.of());
        if (purpose != Purpose.ADMISSION && ids.isEmpty()) return WITHDRAWN;
        var sources = new HashSet<SourceKind>();
        try {
            var state = StoredReceipts.current(check, tools, index, ids, clock, sources, purpose, requested);
            return state == State.WITHDRAWN ? WITHDRAWN : new Comparison(state, Set.copyOf(sources), ids);
        } catch (EvidenceUnavailable unavailable) {
            if (purpose == Purpose.ADMISSION || purpose == Purpose.DELIVERY) throw unavailable;
            return new Comparison(State.UNAVAILABLE, Set.of(), List.of());
        } catch (SecurityException denied) {
            return purpose == Purpose.ADMISSION ? new Comparison(State.UNAVAILABLE, Set.of(), ids) : WITHDRAWN;
        }
    }

    private Comparison comparison(Check check) {
        var access = check.access();
        if (access.savedCase() != null || access.audience().equals("BOARD"))
            return new Comparison(State.SAME, Set.of(), List.of());
        if (!PREPARED.isBound()) return compareNow(check, Purpose.DISPLAY);
        var prepared = PREPARED.get().get(check);
        // The newest finding can change between the read and the lock. Retry with that review instead.
        if (prepared == null) throw new EvidenceUnavailable();
        long workspace = access.workspaceId();
        for (var id : prepared.receipts()) {
            if (!index.hold(workspace, id)) return WITHDRAWN;
        }
        if (!prepared.receipts().equals(receipts(check))) return WITHDRAWN;
        return prepared;
    }

    @Override
    public State compare(PinnedSources.Access access, UUID check, long item, ItemVersion revision) {
        return comparison(new Check(access, check, item, revision)).state();
    }

    @Override
    public Evidence evidence(Check check) {
        var result = compareNow(check, Purpose.DISPLAY);
        return new Evidence(check, result.receipts(), result.state() == State.SAME ? result.sources() : Set.of());
    }

    @Override
    public Set<SourceKind> confirm(Evidence evidence, Set<SourceKind> sources) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new EvidenceUnavailable();
        var check = evidence.check();
        var ids = receipts(check);
        if (!ids.equals(evidence.receipts())) return Set.of();
        var result = compareNow(check, ids, Purpose.OPEN, sources);
        return result.state() == State.SAME ? result.sources() : Set.of();
    }

    @Override
    public void keepFinding(long workspaceId, UUID review, UUID manifest, UUID finding, Set<UUID> inputs) {
        index.keepFinding(workspaceId, review, manifest, finding, inputs);
    }

    @Override
    public boolean permits(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin) {
        if (!access.ownerKind().equals("run") || !access.ownerId().equals(runId.toString())) return false;
        return heldPin(access, access.evidenceOwner(reviewId), pin).isPresent();
    }

    @Override
    public boolean confirmsReaders(PinnedSources.Access access, long itemId, String revision) {
        return operations().confirmsReaders(access.authority(), Long.toString(itemId), revision);
    }

    @Override
    public void erase(long workspaceId, List<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return;
        index.retireReviews(workspaceId, reviewIds);
        for (var review : reviewIds) index.release(workspaceId, "TRACE", review);
    }

    private Optional<ArtifactIndex.Metadata> heldPin(PinnedSources.Access access, UUID reviewId, JsonNode pin) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || sources == null) return Optional.empty();
        try {
            fence.holdForCapture();
            String key = EvidenceKeys.request(
                    access.evidenceOwner(reviewId), Long.parseLong(EvidenceQuery.text(pin, "work")));
            var row = retained(access.workspaceId(), key);
            if (!row.id().toString().equals(pin.at("/manifest/id").asString(""))
                    || !index.hold(access.workspaceId(), row.id())) return Optional.empty();
            var metadata = permitted(access, EvidenceKeys.authority(access, access.evidenceOwner(reviewId)), row);
            return metadata.pin().equals(pin) ? Optional.of(metadata) : Optional.empty();
        } catch (SecurityException | IllegalArgumentException denied) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<List<Long>> resultAccounts(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin) {
        if (!access.ownerKind().equals("run")
                || !access.ownerId().equals(runId.toString())
                || access.savedCase() != null) return Optional.empty();
        return heldPin(access, reviewId, pin)
                .filter(metadata -> reviewId.equals(metadata.reviewId())
                        && !metadata.dependencies().isEmpty())
                .map(ArtifactIndex.Metadata::accounts);
    }

    @Override
    public String availability(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin, long reader) {
        if (reader <= 0) return "unavailable";
        try {
            var key = EvidenceKeys.request(
                    access.evidenceOwner(reviewId), Long.parseLong(EvidenceQuery.text(pin, "work")));
            var row = index.find(access.workspaceId(), key).orElseThrow(SecurityException::new);
            if (!row.id().toString().equals(pin.at("/manifest/id").asString(""))) return "unavailable";
            if ("deleted".equals(row.state())) return "deleted";
            if (row.expiredForRead(clock.instant())) return "expired";
            if (!permits(access, reviewId, runId, pin)) return "unavailable";
            if (reader != access.accountId()) {
                var metadata = row.metadata();
                if (metadata == null
                        || !operations()
                                .permitsReader(
                                        access.authority(),
                                        reader,
                                        EvidenceQuery.text(pin, "work"),
                                        EvidenceQuery.text(pin, "revision"),
                                        metadata.dependencies())) return "unavailable";
            }
            return "available";
        } catch (SecurityException | IllegalArgumentException denied) {
            return "unavailable";
        }
    }

    void checkInputs(PinnedSources.Access access, UUID review, JsonNode pin, long viewer, Set<UUID> inputs) {
        if (!inputs.isEmpty())
            tools.requireVisible(
                    access,
                    access.evidenceOwner(review),
                    Long.parseLong(EvidenceQuery.text(pin, "work")),
                    new ItemVersion(EvidenceQuery.text(pin, "revision"), null),
                    viewer,
                    inputs);
    }

    /** The metadata of the pin that this run may use now. */
    ArtifactIndex.Stored pinned(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin) {
        if (!access.ownerKind().equals("run") || !access.ownerId().equals(runId.toString()))
            throw new SecurityException();
        var owner = access.evidenceOwner(reviewId);
        var row = retained(
                access.workspaceId(), EvidenceKeys.request(owner, Long.parseLong(EvidenceQuery.text(pin, "work"))));
        if (!permitted(access, EvidenceKeys.authority(access, owner), row).pin().equals(pin))
            throw new SecurityException();
        return row;
    }

    private <T> T use(
            PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin, Function<PinnedRead, T> read) {
        if (!access.ownerKind().equals("run") || !access.ownerId().equals(runId.toString()))
            throw new SecurityException();
        String key =
                EvidenceKeys.request(access.evidenceOwner(reviewId), Long.parseLong(EvidenceQuery.text(pin, "work")));
        return use(access, EvidenceKeys.authority(access, access.evidenceOwner(reviewId)), key, pin, read);
    }

    private <T> T use(
            PinnedSources.Access access, String authority, String key, JsonNode pin, Function<PinnedRead, T> read) {
        try (var _ = fence.capture()) {
            var row = retained(access.workspaceId(), key);
            var work = open(access, authority, key, pin, row);
            T value = read.apply(work);
            var current = permitted(access, authority, retained(access.workspaceId(), key));
            if (!pin.equals(current.pin())) throw new SecurityException();
            return value;
        }
    }

    private ArtifactIndex.Stored retained(long workspace, String key) {
        return index.find(workspace, key).filter(ArtifactIndex.Stored::retained).orElseThrow(SecurityException::new);
    }

    private PinnedRead open(
            PinnedSources.Access access, String authority, String key, JsonNode pin, ArtifactIndex.Stored row) {
        var metadata = permitted(access, authority, row);
        if (!pin.equals(metadata.pin())
                || !row.id().toString().equals(pin.at("/manifest/id").asString())) throw new SecurityException();
        var bytes = bytes(access.workspaceId(), key, row);
        if (!CanonicalDigest.sha256Hex(new String(bytes, StandardCharsets.UTF_8))
                .equals(pin.at("/manifest/digest").asString()))
            throw new IllegalStateException("Invalid evidence digest");
        var manifest = JSON.readValue(bytes, Manifest.class);
        var snapshot = manifest.snapshot();
        if (!metadata.dependencies().equals(snapshot.dependencies())
                || !snapshot.revision().equals(pin.path("revision").asString())
                || !snapshot.asOf().toString().equals(pin.path("asOf").asString())) throw new SecurityException();
        String binding = new CanonicalDigest()
                .add(manifest.nonce().toString())
                .add(authority)
                .add(access.ownerKind())
                .add(access.ownerId())
                .hex();
        return new PinnedRead(pin, binding, snapshot);
    }

    private ArtifactIndex.Metadata permitted(PinnedSources.Access access, String authority, ArtifactIndex.Stored row) {
        var metadata = row.metadata();
        if (metadata == null
                || !metadata.authority().equals(authority)
                || !row.state().equals("ready")
                || row.expired(clock.instant())) throw new SecurityException();
        check(access, metadata);
        return metadata;
    }

    void check(PinnedSources.Access access, ArtifactIndex.Metadata metadata) {
        var authority = access.authority();
        var work = EvidenceQuery.text(metadata.pin(), "work");
        var dependencies = metadata.dependencies();
        if (operations().permits(authority, work, EvidenceQuery.text(metadata.pin(), "revision"), dependencies)) return;
        // The work of a saved case goes on. The case keeps the version that it was saved with.
        if (!authority.ownerKind().equals("case")
                || !operations().permitsCase(authority, work, metadata.accounts(), dependencies))
            throw new SecurityException();
    }

    private SourceOperations operations() {
        if (sources == null) throw new SecurityException();
        return sources;
    }

    EvidenceObjects storage() {
        if (objects == null || TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Evidence storage unavailable");
        return objects;
    }
}
