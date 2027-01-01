package de.tum.cit.aet.hephaestus.work.evidence.pin;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.CaseEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.Retention;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.evidence.StrictJson;
import de.tum.cit.aet.hephaestus.work.evidence.UnreadEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.WorkTools;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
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
class EvidenceService implements PinnedEvidence, CaseEvidence, UnreadEvidence {
    static final JsonMapper JSON = StrictJson.configure(JsonMapper.builder()).build();
    private final @Nullable SourceOperations sources;
    private final ArtifactIndex index;
    private final @Nullable EvidenceObjects objects;
    private final PersonDataCopyFence fence;
    private final Clock clock;
    private final Retention retention;
    private final WorkTools tools;
    /** Answers from an immutable commit. Each use passes the access checks before and after, as every other read. */
    private final Cache<PinnedRead.Asked, JsonNode> repositoryReads = Caffeine.newBuilder()
            .maximumWeight(64L * 1024 * 1024)
            .weigher((PinnedRead.Asked key, JsonNode value) -> 1024
                    + value.path("pages")
                            .valueStream()
                            .mapToInt(page -> 2 * page.path("text").asString("").length())
                            .sum())
            .expireAfterWrite(Duration.ofMinutes(15))
            .build();

    EvidenceService(
            @Nullable SourceOperations sources,
            ArtifactIndex index,
            @Nullable EvidenceObjects objects,
            PersonDataCopyFence fence,
            Clock clock,
            Retention retention,
            WorkTools tools) {
        this.sources = sources;
        this.index = index;
        this.objects = objects;
        this.fence = fence;
        this.clock = clock;
        this.retention = retention;
        this.tools = tools;
    }

    record Manifest(UUID nonce, SourceOperations.Snapshot snapshot) {}

    @Override
    public JsonNode resolve(PinnedSources.Access access, String key, JsonNode body) {
        if (!Set.copyOf(body.propertyNames()).equals(Set.of("owner", "audience", "work", "revision"))
                || key.isBlank()
                || key.length() > 1024) throw EvidenceQuery.invalid();
        String authority = EvidenceKeys.session(access, body);
        String work = EvidenceQuery.text(body, "work");
        long item = Long.parseLong(work);
        if (item <= 0 || !Long.toString(item).equals(work)) throw EvidenceQuery.invalid();
        String revision = body.path("revision").isNull() ? null : EvidenceQuery.text(body, "revision");
        var request = new CanonicalDigest()
                .add("resolve")
                .add(access.ownerKind())
                .add(access.ownerId())
                .add(key)
                .hex();
        var result = JSON.createObjectNode();
        var pin = capture(access, request, work, authority, revision, false);
        result.put("state", "available").set("value", pin);
        return result;
    }

    @Override
    public JsonNode read(PinnedSources.Access access, JsonNode body) {
        if (!Set.copyOf(body.propertyNames()).equals(Set.of("owner", "audience", "pin", "query")))
            throw EvidenceQuery.invalid();
        String authority = EvidenceKeys.session(access, body);
        var pin = body.path("pin");
        UUID id = UUID.fromString(EvidenceQuery.text(pin.path("manifest"), "id"));
        var request = index.requestFor(access.workspaceId(), id).orElseThrow(SecurityException::new);
        return use(access, authority, request, pin, work -> work.read(body.path("query")));
    }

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
                work -> read(access, id, work, query).result());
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
        return capture(
                access,
                EvidenceKeys.request(id, itemId),
                Long.toString(itemId),
                EvidenceKeys.authority(access, id),
                revision,
                true);
    }

    @Override
    public void removeCase(long workspaceId, UUID id, long itemId) {
        String key = EvidenceKeys.request(id, itemId);
        var requests = new ArrayList<>(List.of(key));
        for (int part = 2; index.find(workspaceId, EvidenceKeys.part(key, part)).isPresent(); part++)
            requests.add(EvidenceKeys.part(key, part));
        index.retireRequests(workspaceId, requests);
        index.release(workspaceId, "CASE", id);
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
            PinnedSources.Access access,
            String key,
            String work,
            String authority,
            @Nullable String revision,
            boolean saved) {
        long workspace = access.workspaceId();
        String input = new CanonicalDigest()
                .add(key)
                .add(authority)
                .add(work)
                .addNullable(revision)
                .hex();
        try (var _ = fence.capture()) {
            var existing = index.find(workspace, key);
            if (existing.isPresent()) {
                var metadata = permitted(access, authority, existing.orElseThrow());
                if (!input.equals(metadata.requestDigest()))
                    throw new IllegalStateException("Conflicting capture request");
                open(access, authority, key, metadata.pin());
                retain(access, existing.orElseThrow().id(), authority);
                return metadata.pin();
            }
            var snapshot = (saved
                            ? operations().captureCase(access.authority(), work, Objects.requireNonNull(revision))
                            : operations().capture(access.authority(), work, revision))
                    .orElseThrow(SecurityException::new);
            SnapshotCheck.require(snapshot, access);
            if ((revision != null && !revision.equals(snapshot.revision()))
                    || !clock.instant().isBefore(snapshot.expiresAt())) throw new SecurityException();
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
            // Only a personal resolve has no Review or Case to release it.
            var expires = access.ownerKind().equals("personal")
                    ? clock.instant().plus(Duration.ofDays(retention.traceDays()))
                    : null;
            // Reserve the random address before PUT, so a lost response leaves a discoverable copy.
            if (!index.begin(workspace, key, id, expires, metadata)) throw new IllegalStateException("Capture pending");
            // The first object becomes ready last. A reader never sees a copy whose other objects are missing.
            for (int at = ObjectKey.CAPACITY, part = 2; at < bytes.length; at += metadata.bytes(), part++)
                putPart(
                        workspace,
                        EvidenceKeys.part(key, part),
                        expires,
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
        if (access.ownerKind().equals("personal")) return;
        String kind = access.ownerKind().equals("case") ? "CASE" : "TRACE";
        index.retainCapture(access.workspaceId(), manifest, kind, UUID.fromString(access.ownerId()), authority);
    }

    /** Each object has its own row with the same people, sources and expiry, so an erasure finds all of them. */
    private void putPart(
            long workspace, String key, @Nullable Instant expires, ArtifactIndex.Metadata capture, byte[] bytes) {
        var id = UUID.randomUUID();
        var metadata = new ArtifactIndex.Metadata(
                capture.requestDigest(),
                capture.authority(),
                capture.pin(),
                bytes.length,
                capture.accounts(),
                capture.dependencies(),
                capture.reviewId());
        if (!index.begin(workspace, key, id, expires, metadata)) throw new IllegalStateException("Capture pending");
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
    public JsonNode read(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode body) {
        if (!Set.copyOf(body.propertyNames()).equals(Set.of("owner", "audience", "query", "pin"))
                || !body.path("owner").equals(JSON.valueToTree(Map.of("kind", "run", "id", runId.toString())))
                || !access.audience().equals(EvidenceQuery.text(body, "audience"))) throw new SecurityException();
        return use(access, reviewId, runId, body.path("pin"), work -> work.read(body.path("query")));
    }

    @Override
    public JsonNode read(
            PinnedSources.Access access, UUID reviewId, UUID runId, String operation, JsonNode pin, JsonNode input) {
        var query = PartReceipt.query(operation, input);
        return use(
                access,
                reviewId,
                runId,
                pin,
                work -> read(access, access.evidenceOwner(reviewId), work, query)
                        .result());
    }

    private WorkTools.Answer read(PinnedSources.Access access, UUID cause, PinnedRead work, JsonNode query) {
        if (!PartReceipt.accepts(query)) return new WorkTools.Answer(work.read(query), List.of());
        if (!(query instanceof ObjectNode request)) throw EvidenceQuery.invalid();
        var operation = EvidenceQuery.text(request, "op");
        var input = request.deepCopy();
        input.remove("op");
        var result = tools.pinned(
                access,
                cause,
                Long.parseLong(EvidenceQuery.text(work.pin(), "work")),
                work.snapshot().revision(),
                operation,
                input);
        return new WorkTools.Answer(PartReceipt.answer(work, query, result.result()), result.writers());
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
    public Optional<Verified> verified(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode closure) {
        if (!runId.toString().equals(closure.path("run").asString(""))
                || !reviewId.toString().equals(closure.path("review").asString(""))) return Optional.empty();
        return use(access, reviewId, runId, closure.path("pin"), work -> {
            var coverage =
                    new EvidenceCoverage(work, query -> read(access, access.evidenceOwner(reviewId), work, query));
            return coverage.verifies(closure)
                    ? Optional.of(new Verified(coverage.cited(), work.snapshot().sections()))
                    : Optional.empty();
        });
    }

    @Override
    public boolean permits(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin) {
        if (!access.ownerKind().equals("run") || !access.ownerId().equals(runId.toString())) return false;
        return heldPin(access, access.evidenceOwner(reviewId), pin).isPresent();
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
            var row = index.find(access.workspaceId(), key).orElseThrow(SecurityException::new);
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
            if ("expired".equals(row.state()) || row.expired(clock.instant())) return "expired";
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

    /** The metadata of the pin that this run may use now. */
    ArtifactIndex.Stored pinned(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin) {
        if (!access.ownerKind().equals("run") || !access.ownerId().equals(runId.toString()))
            throw new SecurityException();
        var owner = access.evidenceOwner(reviewId);
        var row = index.find(
                        access.workspaceId(),
                        EvidenceKeys.request(owner, Long.parseLong(EvidenceQuery.text(pin, "work"))))
                .orElseThrow(SecurityException::new);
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
            var work = open(access, authority, key, pin);
            T value = read.apply(work);
            var current = permitted(
                    access, authority, index.find(access.workspaceId(), key).orElseThrow(SecurityException::new));
            if (!pin.equals(current.pin())) throw new SecurityException();
            return value;
        }
    }

    private PinnedRead open(PinnedSources.Access access, String authority, String key, JsonNode pin) {
        var row = index.find(access.workspaceId(), key).orElseThrow(SecurityException::new);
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
        return new PinnedRead(
                pin,
                binding,
                snapshot,
                access.workspaceId(),
                tree -> operations()
                        .files(access.authority(), EvidenceQuery.text(pin, "work"), snapshot.revision(), tree)
                        .orElseThrow(SecurityException::new),
                repositoryReads);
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
