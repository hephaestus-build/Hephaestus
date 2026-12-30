package de.tum.cit.aet.hephaestus.work.evidence.pin;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.evidence.StrictJson;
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
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
class EvidenceService implements PinnedEvidence {
    private static final JsonMapper JSON =
            StrictJson.configure(JsonMapper.builder()).build();
    private final @Nullable SourceOperations sources;
    private final ArtifactIndex index;
    private final @Nullable EvidenceObjects objects;
    private final PersonDataCopyFence fence;
    private final Clock clock;
    /** Answers from an immutable commit. Each use passes the access checks before and after, as every other read. */
    private final Cache<List<Object>, JsonNode> repositoryReads = Caffeine.newBuilder()
            .maximumWeight(64L * 1024 * 1024)
            .weigher((List<Object> key, JsonNode value) -> 1024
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
            Clock clock) {
        this.sources = sources;
        this.index = index;
        this.objects = objects;
        this.fence = fence;
        this.clock = clock;
    }

    private record Manifest(UUID nonce, SourceOperations.Snapshot snapshot) {}

    private static String authority(PinnedSources.Access access, UUID review) {
        return new CanonicalDigest()
                .add(Long.toString(access.workspaceId()))
                .add(review.toString())
                .add(access.audience())
                .add(Long.toString(access.accountId()))
                .add(Long.toString(access.generation()))
                .hex();
    }

    private static String request(UUID review, long itemId) {
        return new CanonicalDigest()
                .add("review")
                .add(review.toString())
                .add(Long.toString(itemId))
                .hex();
    }

    @Override
    public JsonNode resolve(PinnedSources.Access access, String key, JsonNode body) {
        if (!Set.copyOf(body.propertyNames()).equals(Set.of("owner", "audience", "work", "revision"))
                || key.isBlank()
                || key.length() > 1024) throw EvidenceQuery.invalid();
        String authority = session(access, body);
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
        var pin = capture(access, request, work, authority, revision);
        result.put("state", "available").set("value", pin);
        return result;
    }

    @Override
    public JsonNode read(PinnedSources.Access access, JsonNode body) {
        if (!Set.copyOf(body.propertyNames()).equals(Set.of("owner", "audience", "pin", "query")))
            throw EvidenceQuery.invalid();
        String authority = session(access, body);
        var pin = body.path("pin");
        UUID id = UUID.fromString(EvidenceQuery.text(pin.path("manifest"), "id"));
        var request = index.requestFor(access.workspaceId(), id).orElseThrow(SecurityException::new);
        return use(access, authority, request, pin, work -> work.read(body.path("query")));
    }

    private static String session(PinnedSources.Access access, JsonNode body) {
        var owner = switch (access.ownerKind()) {
            case "mentor" -> Map.of("kind", "mentor", "person", access.ownerId());
            case "calibration" -> Map.of("kind", "calibration", "id", access.ownerId());
            default -> throw new SecurityException();
        };
        if (access.accountId() <= 0
                || !access.audience().equals(EvidenceQuery.text(body, "audience"))
                || !body.path("owner").equals(JSON.valueToTree(owner))
                || (access.ownerKind().equals("mentor") && !access.ownerId().equals(Long.toString(access.accountId()))))
            throw new SecurityException();
        return new CanonicalDigest()
                .add("session")
                .add(JSON.writeValueAsString(access))
                .hex();
    }

    @Override
    public boolean permitsCase(PinnedSources.Access access, UUID id, JsonNode pin) {
        return access.ownerKind().equals("calibration")
                && access.ownerId().equals(id.toString())
                && access.accountId() > 0
                && access.audience().equals("OPERATIONAL")
                && access.savedCase() == null
                && heldPin(access, id, pin).isPresent();
    }

    @Override
    public JsonNode readCase(PinnedSources.Access access, UUID id, JsonNode pin, JsonNode query) {
        if (!access.ownerKind().equals("calibration")
                || !access.ownerId().equals(id.toString())
                || access.accountId() <= 0
                || !access.audience().equals("OPERATIONAL")) throw new SecurityException();
        return use(
                access,
                authority(access, id),
                request(id, Long.parseLong(EvidenceQuery.text(pin, "work"))),
                pin,
                work -> work.read(query));
    }

    @Override
    public JsonNode saveCase(PinnedSources.Access access, UUID id, long itemId, String revision) {
        if (!access.ownerKind().equals("calibration")
                || !access.ownerId().equals(id.toString())
                || access.accountId() <= 0
                || !access.audience().equals("OPERATIONAL")
                || itemId <= 0
                || revision.isBlank()
                || revision.length() > 1024) throw new SecurityException();
        return capture(access, request(id, itemId), Long.toString(itemId), authority(access, id), revision);
    }

    @Override
    public JsonNode pin(PinnedSources.Access access, UUID reviewId, long itemId, String revision) {
        if (!access.ownerKind().equals("review")
                || !access.ownerId().equals(reviewId.toString())
                || !Set.of("BOARD", "PERSONAL", "OPERATIONAL").contains(access.audience())
                || itemId <= 0
                || revision.isBlank()
                || revision.length() > 1024) throw new SecurityException();
        return capture(access, request(reviewId, itemId), Long.toString(itemId), authority(access, reviewId), revision);
    }

    private JsonNode capture(
            PinnedSources.Access access, String key, String work, String authority, @Nullable String revision) {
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
                return metadata.pin();
            }
            var snapshot =
                    operations().capture(access.authority(), work, revision).orElseThrow(SecurityException::new);
            validate(snapshot, access);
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
                    Math.min(bytes.length, EvidenceObjects.MAX_BYTES),
                    accounts.stream().sorted().toList(),
                    snapshot.dependencies(),
                    access.ownerKind().equals("review") ? UUID.fromString(access.ownerId()) : null);
            var store = storage();
            check(access, metadata);
            var last = snapshot.asOf().plus(LONGEST);
            var expires = snapshot.expiresAt().isBefore(last) ? snapshot.expiresAt() : last;
            // Reserve the random address before PUT, so a lost response leaves a discoverable copy.
            if (!index.begin(workspace, key, id, expires, metadata)) throw new IllegalStateException("Capture pending");
            // The first object becomes ready last. A reader never sees a copy whose other objects are missing.
            for (int at = EvidenceObjects.MAX_BYTES, part = 2; at < bytes.length; at += metadata.bytes(), part++)
                putPart(
                        workspace,
                        partKey(key, part),
                        expires,
                        metadata,
                        Arrays.copyOfRange(bytes, at, Math.min(bytes.length, at + metadata.bytes())));
            String version = store.put(workspace, id, Arrays.copyOf(bytes, metadata.bytes()));
            check(access, metadata);
            if (!index.publish(workspace, id, version)) throw new SecurityException();
            return pin;
        }
    }

    private static String partKey(String key, int part) {
        return new CanonicalDigest().add("capture-part").add(key).addInt(part).hex();
    }

    /** Each object has its own row with the same people, sources and expiry, so an erasure finds all of them. */
    private void putPart(long workspace, String key, Instant expires, ArtifactIndex.Metadata capture, byte[] bytes) {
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
        if (!index.publish(workspace, id, storage().put(workspace, id, bytes))) throw new SecurityException();
    }

    /** A first object that is full can have more after it. The digest of the pin covers all of them. */
    private byte[] bytes(long workspace, String key, ArtifactIndex.Stored first) {
        var all = new ByteArrayOutputStream();
        var row = Optional.of(first);
        for (int part = 2; row.isPresent(); part++) {
            var metadata = row.get().metadata();
            var version = row.get().version();
            if (metadata == null
                    || version == null
                    || !row.get().state().equals("ready")
                    || !clock.instant().isBefore(row.get().expiresAt())) throw new SecurityException();
            all.writeBytes(storage().get(workspace, row.get().id(), version, metadata.bytes()));
            row = metadata.bytes() < EvidenceObjects.MAX_BYTES
                    ? Optional.empty()
                    : index.find(workspace, partKey(key, part));
        }
        return all.toByteArray();
    }

    private static void validate(SourceOperations.Snapshot snapshot, PinnedSources.Access access) {
        if (snapshot.receipt().isBlank()
                || snapshot.dependencies().isEmpty()
                || snapshot.dependencies().stream().anyMatch(String::isBlank)
                || snapshot.accounts().stream().anyMatch(id -> id <= 0)
                || snapshot.sections().isEmpty()
                || !snapshot.asOf().isBefore(snapshot.expiresAt())) throw EvidenceQuery.invalid();
        boolean board = access.audience().equals("BOARD");
        if (board && (access.accountId() <= 0 || !snapshot.accounts().contains(access.accountId())))
            throw new SecurityException();
        var scopes = new HashSet<String>();
        var sources = new HashSet<String>();
        for (var section : snapshot.sections()) {
            if (!scopes.add(section.scope()) || !EvidenceQuery.SCOPES.contains(section.scope()))
                throw EvidenceQuery.invalid();
            switch (section.status()) {
                case "complete" -> {
                    if (!section.omissions().isEmpty()) throw EvidenceQuery.invalid();
                }
                case "partial" -> {}
                case "unsupported", "unavailable", "withheld" -> {
                    if (!section.entries().isEmpty()) throw EvidenceQuery.invalid();
                }
                default -> throw EvidenceQuery.invalid();
            }
            for (var entry : section.entries()) {
                if (entry.kind().value().equals("design.work.elements") && !board) throw new SecurityException();
                EvidenceQuery.path(entry.path());
                if (entry.source().isBlank()
                        || entry.revision().isBlank()
                        || entry.source().length() > 1024
                        || entry.revision().length() > 1024
                        || !sources.add(entry.source())
                        || sources.size() > 50000) throw EvidenceQuery.invalid();
            }
        }
    }

    @Override
    public JsonNode read(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode body) {
        if (!Set.copyOf(body.propertyNames()).equals(Set.of("owner", "audience", "query", "pin"))
                || !body.path("owner").equals(JSON.valueToTree(Map.of("kind", "run", "id", runId.toString())))
                || !access.audience().equals(EvidenceQuery.text(body, "audience"))) throw new SecurityException();
        return use(access, reviewId, runId, body.path("pin"), work -> work.read(body.path("query")));
    }

    @Override
    public Optional<Map<String, PinnedSources.Entry>> verified(
            PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode closure) {
        if (!runId.toString().equals(closure.path("run").asString(""))
                || !reviewId.toString().equals(closure.path("review").asString(""))) return Optional.empty();
        return use(access, reviewId, runId, closure.path("pin"), work -> {
            var coverage = new EvidenceCoverage(work);
            return coverage.verifies(closure) ? Optional.of(coverage.cited()) : Optional.empty();
        });
    }

    @Override
    public boolean permits(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin) {
        if (!access.ownerKind().equals("run") || !access.ownerId().equals(runId.toString())) return false;
        return heldPin(access, access.evidenceOwner(reviewId), pin).isPresent();
    }

    private Optional<ArtifactIndex.Metadata> heldPin(PinnedSources.Access access, UUID reviewId, JsonNode pin) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || sources == null) return Optional.empty();
        try {
            fence.holdForCapture();
            String key = request(access.evidenceOwner(reviewId), Long.parseLong(EvidenceQuery.text(pin, "work")));
            var row = index.find(access.workspaceId(), key).orElseThrow(SecurityException::new);
            if (!row.id().toString().equals(pin.at("/manifest/id").asString(""))
                    || !index.hold(access.workspaceId(), row.id())) return Optional.empty();
            var metadata = permitted(access, authority(access, access.evidenceOwner(reviewId)), row);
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
            var key = request(access.evidenceOwner(reviewId), Long.parseLong(EvidenceQuery.text(pin, "work")));
            var row = index.find(access.workspaceId(), key).orElseThrow(SecurityException::new);
            if (!row.id().toString().equals(pin.at("/manifest/id").asString(""))) return "unavailable";
            if ("deleted".equals(row.state())) return "deleted";
            if ("expired".equals(row.state()) || !clock.instant().isBefore(row.expiresAt())) return "expired";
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

    private static String detailKey(UUID runId, String id, int part) {
        return new CanonicalDigest()
                .add("detail")
                .add(runId.toString())
                .add(id)
                .addInt(part)
                .hex();
    }

    /** The metadata of the pin that this run may use now. */
    private ArtifactIndex.Stored pinned(PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin) {
        if (!access.ownerKind().equals("run") || !access.ownerId().equals(runId.toString()))
            throw new SecurityException();
        var owner = access.evidenceOwner(reviewId);
        var row = index.find(access.workspaceId(), request(owner, Long.parseLong(EvidenceQuery.text(pin, "work"))))
                .orElseThrow(SecurityException::new);
        if (!permitted(access, authority(access, owner), row).pin().equals(pin)) throw new SecurityException();
        return row;
    }

    @Override
    public void keepDetail(
            PinnedSources.Access access,
            UUID reviewId,
            UUID runId,
            JsonNode pin,
            DetailPart part,
            List<KeptDetail> continued) {
        long workspace = access.workspaceId();
        byte[] bytes = part.text().getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 || bytes.length > EvidenceObjects.MAX_BYTES) throw EvidenceQuery.invalid();
        var request =
                new CanonicalDigest().add(part.digest()).addInt(part.parts()).add(part.text());
        for (var text : continued) request.add(text.runId().toString()).add(text.id());
        String input = request.hex();
        try (var _ = fence.capture()) {
            var source = pinned(access, reviewId, runId, pin);
            var origin = Objects.requireNonNull(source.metadata());
            var store = storage();
            String key = detailKey(runId, part.id(), part.part());
            var existing = index.find(workspace, key);
            UUID id = existing.map(ArtifactIndex.Stored::id).orElseGet(UUID::randomUUID);
            if (existing.isPresent()) {
                var metadata = existing.orElseThrow().metadata();
                if (metadata == null) throw new IllegalArgumentException("gone");
                if (!input.equals(metadata.requestDigest())) throw new IllegalArgumentException("conflict");
                if (existing.orElseThrow().state().equals("ready")) return;
            } else {
                var accounts = new HashSet<>(origin.accounts());
                var dependencies = new TreeSet<>(origin.dependencies());
                var expires = source.expiresAt();
                for (var text : continued(workspace, continued)) {
                    var earlier = Objects.requireNonNull(text.metadata());
                    accounts.addAll(earlier.accounts());
                    dependencies.addAll(earlier.dependencies());
                    if (text.expiresAt().isBefore(expires)) expires = text.expiresAt();
                }
                if (access.accountId() > 0) accounts.add(access.accountId());
                var reference = JSON.createObjectNode()
                        .put("id", part.id())
                        .put("digest", part.digest())
                        .put("parts", part.parts());
                var metadata = new ArtifactIndex.Metadata(
                        input,
                        ArtifactIndex.DETAIL,
                        reference,
                        bytes.length,
                        accounts.stream().sorted().toList(),
                        List.copyOf(dependencies),
                        reviewId);
                if (!index.begin(workspace, key, id, expires, metadata))
                    throw new IllegalStateException("Detail pending");
            }
            // The reply of an earlier PUT can be lost after the bucket stored the object.
            String version = store.recover(workspace, id).orElseGet(() -> store.put(workspace, id, bytes));
            check(access, origin);
            // A source can be removed during the PUT. Its removal reaches this row only after `begin`.
            continued(workspace, continued);
            if (!index.publish(workspace, id, version)) throw new SecurityException();
        }
    }

    /** The first part of each text. All parts of a text carry the same people, sources and expiry. */
    private List<ArtifactIndex.Stored> continued(long workspace, List<KeptDetail> texts) {
        return texts.stream()
                .map(text -> index.find(workspace, detailKey(text.runId(), text.id(), 1))
                        .filter(row -> row.metadata() != null && row.state().equals("ready"))
                        .filter(row -> clock.instant().isBefore(row.expiresAt()))
                        .orElseThrow(() -> new IllegalArgumentException("gone")))
                .toList();
    }

    @Override
    public Detail detail(
            PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin, String id, String digest) {
        long workspace = access.workspaceId();
        try (var _ = fence.capture()) {
            pinned(access, reviewId, runId, pin);
            var text = new StringBuilder();
            int parts = 1;
            for (int part = 1; part <= parts; part++) {
                var row = index.find(workspace, detailKey(runId, id, part)).orElse(null);
                if (row == null) return new Detail("unavailable", null);
                if (row.state().equals("deleted")) return new Detail("deleted", null);
                if (row.state().equals("expired") || !clock.instant().isBefore(row.expiresAt()))
                    return new Detail("expired", null);
                var metadata = row.metadata();
                String version = row.version();
                if (metadata == null
                        || version == null
                        || !row.state().equals("ready")
                        || !digest.equals(metadata.pin().path("digest").asString("")))
                    return new Detail("unavailable", null);
                parts = metadata.pin().path("parts").asInt();
                text.append(new String(
                        storage().get(workspace, row.id(), version, metadata.bytes()), StandardCharsets.UTF_8));
            }
            String value = text.toString();
            if (!CanonicalDigest.sha256Hex(value).equals(digest)) return new Detail("unavailable", null);
            return new Detail("available", value);
        } catch (SecurityException denied) {
            return new Detail("unavailable", null);
        }
    }

    @Override
    public void retireDetails(long workspaceId, List<UUID> reviewIds) {
        if (!reviewIds.isEmpty()) index.retireDetails(workspaceId, reviewIds);
    }

    @Override
    public void retireDetails(long workspaceId, UUID runId, List<String> ids) {
        var requests = new ArrayList<String>();
        for (String id : ids) {
            // All parts of a step end together, so a first part that is gone leaves no other.
            index.find(workspaceId, detailKey(runId, id, 1))
                    .map(ArtifactIndex.Stored::metadata)
                    .ifPresent(first -> {
                        int parts = first.pin().path("parts").asInt();
                        for (int part = 1; part <= parts; part++) requests.add(detailKey(runId, id, part));
                    });
        }
        if (!requests.isEmpty()) index.retireRequests(workspaceId, requests);
    }

    private <T> T use(
            PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin, Function<PinnedRead, T> read) {
        if (!access.ownerKind().equals("run") || !access.ownerId().equals(runId.toString()))
            throw new SecurityException();
        String key = request(access.evidenceOwner(reviewId), Long.parseLong(EvidenceQuery.text(pin, "work")));
        return use(access, authority(access, access.evidenceOwner(reviewId)), key, pin, read);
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
                || !snapshot.asOf().toString().equals(pin.path("asOf").asString())
                || !clock.instant().isBefore(snapshot.expiresAt())) throw new SecurityException();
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
                || !clock.instant().isBefore(row.expiresAt())) throw new SecurityException();
        check(access, metadata);
        return metadata;
    }

    private void check(PinnedSources.Access access, ArtifactIndex.Metadata metadata) {
        if (!operations()
                .permits(
                        access.authority(),
                        EvidenceQuery.text(metadata.pin(), "work"),
                        EvidenceQuery.text(metadata.pin(), "revision"),
                        metadata.dependencies())) throw new SecurityException();
    }

    private SourceOperations operations() {
        if (sources == null) throw new SecurityException();
        return sources;
    }

    private EvidenceObjects storage() {
        if (objects == null || TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Evidence storage unavailable");
        return objects;
    }
}
