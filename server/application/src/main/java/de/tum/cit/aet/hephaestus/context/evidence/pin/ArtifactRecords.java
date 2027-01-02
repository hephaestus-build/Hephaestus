package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolChangeEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.ArtifactsRetiring;
import de.tum.cit.aet.hephaestus.context.evidence.ArtifactsRetiring.Reason;
import de.tum.cit.aet.hephaestus.context.evidence.CaseEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.CopiedItems;
import de.tum.cit.aet.hephaestus.context.evidence.EvidenceWriters;
import de.tum.cit.aet.hephaestus.context.evidence.pin.ArtifactRepository.AddedRow;
import de.tum.cit.aet.hephaestus.context.evidence.pin.ArtifactRepository.CandidateRow;
import de.tum.cit.aet.hephaestus.context.evidence.pin.ArtifactRepository.Reservation;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
@Transactional
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ArtifactRecords implements ArtifactIndex, CopiedItems, EvidenceWriters, CaseEvidence.Removal {
    /** What the {@code metadata} column keeps. The people and the sources of a copy have rows of their own. */
    record Details(String requestDigest, String authority, JsonNode pin, int bytes) {}

    private final ArtifactRepository rows;
    private final SystemSecrets secrets;
    private final ObjectMapper mapper;
    private final OwnerScope owners;
    private final ApplicationEventPublisher events;
    private final WorkspaceLocks workspaces;
    private final List<ToolChangeEvidence> changes;

    private void bind(long workspaceId) {
        if (workspaceId <= 0) throw new SecurityException();
        owners.keepWorkspaceJob(workspaceId);
    }

    /** Keep the caller's account transaction suspended, with its binding intact. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public <T> T inWorkspace(long workspaceId, Supplier<T> action) {
        bind(workspaceId);
        return action.get();
    }

    /** The items of the workspace that hold work of this person, each with the time of its first. */
    public Map<Long, Instant> work(
            long workspaceId, @Nullable Long account, List<Long> users, List<Long> documents, String[] writers) {
        bind(workspaceId);
        var found = new ArrayList<>(
                rows.work(workspaceId, account, users.toArray(Long[]::new), documents.toArray(Long[]::new), writers));
        if (account != null) {
            owners.ofJob(account);
            found.addAll(rows.captured(workspaceId, account));
        }
        return found.stream()
                .collect(Collectors.toMap(
                        ArtifactRepository.WorkRow::getItemId,
                        ArtifactRepository.WorkRow::getSince,
                        (first, second) -> first.isBefore(second) ? first : second));
    }

    @Override
    public Optional<Stored> find(long workspaceId, String request) {
        bind(workspaceId);
        return rows.find(workspaceId, request).map(row -> stored(workspaceId, row));
    }

    private Stored stored(long workspaceId, ArtifactRepository.StoredRow row) {
        return new Stored(
                row.getId(),
                row.getExpiresAt(),
                row.getState(),
                row.getObjectVersion(),
                metadata(workspaceId, row),
                row.getRetained());
    }

    private @Nullable Metadata metadata(long workspaceId, ArtifactRepository.StoredRow row) {
        String json = row.getMetadata();
        if (json == null) return null;
        var details = mapper.readValue(json, Details.class);
        return new Metadata(
                details.requestDigest(),
                details.authority(),
                details.pin(),
                details.bytes(),
                List.of(row.getPeople()),
                List.of(row.getSources()),
                row.getReviewId(),
                ObjectKey.open(secrets, workspaceId, row.getId(), Objects.requireNonNull(row.getObjectKey())));
    }

    @Override
    public Optional<String> requestFor(long workspaceId, UUID id) {
        bind(workspaceId);
        return rows.requestKey(workspaceId, id);
    }

    /** The caller can hold the binding of an account, so this read has its own transaction. */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Set<UUID> without(long workspaceId, Set<UUID> copies, Collection<Long> itemIds) {
        if (copies.isEmpty()) return Set.of();
        bind(workspaceId);
        var sources = rows.sources(workspaceId, copies.toArray(UUID[]::new));
        // A key is a digest, so it names its item only when the item is known.
        var keys = itemIds.stream()
                .map(id -> SourceDependencies.item(workspaceId, id))
                .collect(Collectors.toSet());
        var proven = new HashSet<UUID>();
        sources.forEach(source -> proven.add(source.getArtifactId()));
        sources.stream()
                .filter(source -> keys.contains(source.getSourceKey()))
                .forEach(source -> proven.remove(source.getArtifactId()));
        return proven;
    }

    @Override
    public Optional<UUID> version(long workspaceId, String identity) {
        bind(workspaceId);
        var matches = rows.version(workspaceId, identity);
        if (matches.size() > 1) throw new SecurityException();
        return matches.stream().findFirst();
    }

    @Override
    public boolean hold(long workspaceId, UUID id) {
        bind(workspaceId);
        return rows.lockReady(workspaceId, id).isPresent();
    }

    @Override
    public void commitCase(long workspaceId, UUID owner) {
        bind(workspaceId);
        if (rows.commitCase(workspaceId, owner) == 0) throw new SecurityException();
    }

    /** The sweep holds the exclusive copy fence. No save can still be in progress. */
    public void releaseAbandonedCases(long workspaceId, int limit) {
        bind(workspaceId);
        for (var owner : rows.abandonedCases(workspaceId, limit)) release(workspaceId, "SAVING", owner);
    }

    @Override
    public void retainCapture(long workspaceId, UUID manifest, String kind, UUID owner, String authority) {
        bind(workspaceId);
        var family = rows.family(workspaceId, manifest);
        if (family.stream().noneMatch(row -> row.getId().equals(manifest))) throw new SecurityException();
        var reference = mapper.createObjectNode().put("address", manifest.toString());
        for (var row : family) recordRead(workspaceId, row.getId(), kind, owner, authority, reference, null);
    }

    @Override
    public void recordRead(
            long workspaceId,
            UUID object,
            String kind,
            UUID owner,
            String authority,
            JsonNode address,
            @Nullable Long connectionId) {
        bind(workspaceId);
        if (!workspaces.holdActive(workspaceId) || rows.retain(workspaceId, object) != 1) throw new SecurityException();
        var part = address.path("address");
        if (part.isObject() && (kind.equals("TRACE") || kind.equals("SAVING") || kind.equals("CASE"))) {
            if (!rows.lockReader(workspaceId, authority)) throw new SecurityException();
            var prior = previous(workspaceId, authority, part);
            if (prior.isPresent()
                    && !object.toString().equals(prior.get().path("object").asString())) throw new SecurityException();
        }
        if (rows.recordRead(
                        workspaceId, object, kind, owner, authority, mapper.writeValueAsString(address), connectionId)
                != 1) throw new SecurityException();
    }

    @Override
    public void keepFinding(long workspaceId, UUID review, UUID manifest, UUID finding, Set<UUID> inputs) {
        bind(workspaceId);
        var parts = new TreeSet<>(inputs);
        for (var member : rows.family(workspaceId, manifest)) parts.add(member.getId());
        if (!parts.contains(manifest)) throw new SecurityException();
        keepInputs(workspaceId, review, "FINDING", finding, parts);
    }

    @Override
    public void keepCheck(long workspaceId, UUID review, UUID check, Set<UUID> receipts) {
        bind(workspaceId);
        keepInputs(workspaceId, review, "CHECK", check, new TreeSet<>(receipts));
    }

    private void keepInputs(long workspaceId, UUID review, String kind, UUID owner, Set<UUID> parts) {
        if (parts.isEmpty()) return;
        for (var id : parts) if (rows.lockReady(workspaceId, id).isEmpty()) throw new SecurityException();
        var authority = new CanonicalDigest().add(kind).add(owner.toString()).hex();
        if (rows.keepInputs(workspaceId, review, kind, owner, authority, parts.toArray(UUID[]::new)) != parts.size())
            throw new SecurityException();
    }

    @Override
    public List<UUID> receipts(long workspaceId, UUID check) {
        bind(workspaceId);
        return rows.receipts(workspaceId, check);
    }

    @Override
    public Map<UUID, Instant> times(long workspaceId, Collection<UUID> checks) {
        bind(workspaceId);
        if (checks.isEmpty()) return Map.of();
        return rows.times(workspaceId, checks.toArray(UUID[]::new)).stream()
                .collect(Collectors.toMap(
                        ArtifactRepository.FirstRead::getCheckId, ArtifactRepository.FirstRead::getReadAt));
    }

    @Override
    public void endTrace(long workspaceId, UUID owner) {
        bind(workspaceId);
        rows.endTrace(workspaceId, owner);
    }

    /** Under the exclusive capture fence, release only Work. Findings, Cases and traces retain their own inputs. */
    public void releaseSupersededChanges(long workspaceId, int limit) {
        bind(workspaceId);
        for (var tool : changes) {
            for (var owner : tool.superseded(workspaceId, limit)) release(workspaceId, "WORK", owner);
        }
    }

    public void releaseEndedTraces(long workspaceId, Instant cutoff, int limit) {
        bind(workspaceId);
        rows.releaseEndedTraces(workspaceId, cutoff, limit);
    }

    @Override
    public void release(long workspaceId, String kind, UUID owner) {
        bind(workspaceId);
        if (!rows.release(workspaceId, kind, owner)) throw new IllegalStateException();
    }

    @Override
    public Optional<JsonNode> previous(long workspaceId, String authority, JsonNode address) {
        bind(workspaceId);
        var matches = rows.previous(workspaceId, authority, mapper.writeValueAsString(address));
        if (matches.size() > 1) throw new SecurityException();
        return matches.stream().findFirst().map(mapper::readTree);
    }

    @Override
    public List<JsonNode> reads(long workspaceId, String authority) {
        bind(workspaceId);
        return rows.reads(workspaceId, authority).stream().map(mapper::readTree).toList();
    }

    @Override
    public List<UUID> opened(long workspaceId, String kind, UUID owner) {
        bind(workspaceId);
        return rows.opened(workspaceId, kind, owner);
    }

    @Override
    public List<JsonNode> projections(long workspaceId, Collection<UUID> parts) {
        bind(workspaceId);
        return rows.projections(workspaceId, parts.toArray(UUID[]::new)).stream()
                .map(mapper::readTree)
                .toList();
    }

    @Override
    public boolean begin(long workspaceId, String request, UUID id, @Nullable Instant expires, Metadata metadata) {
        bind(workspaceId);
        // A purge can end between the check of the source and this write. No later step would find the new copy.
        if (!workspaces.holdActive(workspaceId)) return false;
        var details = new Details(metadata.requestDigest(), metadata.authority(), metadata.pin(), metadata.bytes());
        return rows.reserve(
                        workspaceId,
                        new Reservation(id, request, expires, mapper.writeValueAsString(details), metadata.reviewId()),
                        metadata.key().seal(secrets, workspaceId, id),
                        metadata.dependencies().toArray(String[]::new),
                        metadata.accounts().toArray(Long[]::new))
                > 0;
    }

    @Override
    public void addWriters(long workspaceId, JsonNode pin, Writers writers) {
        addPeople(
                workspaceId,
                UUID.fromString(EvidenceQuery.text(pin.path("manifest"), "id")),
                writers.keys(),
                writers.accounts());
    }

    private void addPeople(long workspaceId, UUID id, Collection<String> writers, Collection<Long> accounts) {
        if (writers.isEmpty() && accounts.isEmpty()) return;
        bind(workspaceId);
        rows.addPeople(workspaceId, id, writers.toArray(String[]::new), accounts.toArray(Long[]::new));
    }

    @Override
    public void addPeopleOf(long workspaceId, UUID id, Collection<UUID> others) {
        bind(workspaceId);
        var added = rows.added(workspaceId, others.toArray(UUID[]::new));
        addPeople(
                workspaceId,
                id,
                added.stream()
                        .map(AddedRow::getSourceKey)
                        .filter(Objects::nonNull)
                        .toList(),
                added.stream()
                        .map(AddedRow::getAccountId)
                        .filter(Objects::nonNull)
                        .toList());
    }

    @Override
    public boolean publish(long workspaceId, UUID id, String version) {
        bind(workspaceId);
        return rows.publish(workspaceId, id, version) == 1;
    }

    static String historyKey(UUID id) {
        return "history:" + id;
    }

    // Do not lock an artifact while waiting for a Review. Admission already holds the Review when it checks the pin.
    private int retire(long workspaceId, List<CandidateRow> candidates, Reason reason) {
        if (candidates.isEmpty()) return 0;
        var links = candidates.stream()
                .filter(row -> row.getReviewId() != null)
                .map(row -> new ArtifactsRetiring.Link(
                        Objects.requireNonNull(row.getReviewId()),
                        row.getId(),
                        historyKey(row.getId()).equals(row.getRequestKey())))
                .toList();
        if (!links.isEmpty()) events.publishEvent(new ArtifactsRetiring(workspaceId, links, reason));
        var ids = candidates.stream().map(CandidateRow::getId).toArray(UUID[]::new);
        return rows.retire(workspaceId, ids, reason == Reason.EXPIRED);
    }

    public int retire(long workspaceId, String dependency, @Nullable Long account) {
        bind(workspaceId);
        return retire(workspaceId, rows.ofSource(workspaceId, dependency, account), Reason.WITHDRAWN);
    }

    public int retirePerson(long workspaceId, @Nullable Long account, List<String> writers, List<UUID> frozen) {
        bind(workspaceId);
        var candidates =
                rows.ofPerson(workspaceId, frozen.toArray(UUID[]::new), account, writers.toArray(String[]::new));
        return retire(workspaceId, candidates, Reason.WITHDRAWN);
    }

    public void purge(long workspaceId) {
        bind(workspaceId);
        retire(workspaceId, rows.ofWorkspace(workspaceId), Reason.PURGED);
    }

    @Override
    public void retireDetails(long workspaceId, List<UUID> reviews) {
        bind(workspaceId);
        retire(workspaceId, rows.ofReviews(workspaceId, reviews.toArray(UUID[]::new), DETAIL), Reason.PURGED);
    }

    @Override
    public void retireReviews(long workspaceId, List<UUID> reviews) {
        bind(workspaceId);
        retire(workspaceId, rows.ofReviews(workspaceId, reviews.toArray(UUID[]::new), null), Reason.PURGED);
    }

    @Override
    public void removeCase(long workspaceId, UUID id, long itemId) {
        bind(workspaceId);
        String key = EvidenceKeys.request(id, itemId);
        var requests = new ArrayList<>(List.of(key));
        for (int part = 2; rows.hasRequest(workspaceId, EvidenceKeys.part(key, part)); part++)
            requests.add(EvidenceKeys.part(key, part));
        retireRequests(workspaceId, requests);
        release(workspaceId, "CASE", id);
        release(workspaceId, "SAVING", id);
    }

    @Override
    public void retireRequests(long workspaceId, List<String> requests) {
        bind(workspaceId);
        retire(workspaceId, rows.ofRequests(workspaceId, requests.toArray(String[]::new)), Reason.PURGED);
    }

    record Address(long workspaceId, UUID id) {}

    /** Invalidate before any network call, including after a crash between PUT and publication. */
    public List<Address> due(long workspaceId, int limit) {
        bind(workspaceId);
        // ArtifactExpiry holds the exclusive copy fence until this transaction commits.
        var candidates = rows.due(workspaceId, limit);
        retire(workspaceId, candidates, Reason.EXPIRED);
        return candidates.stream()
                .map(row -> new Address(workspaceId, row.getId()))
                .toList();
    }

    public void removed(Address address) {
        bind(address.workspaceId());
        rows.removed(address.workspaceId(), address.id());
    }

    record Copy(Stored row, String request, List<String> members) {}

    public List<Copy> page(long workspaceId, UUID after, String[] writers, boolean own) {
        bind(workspaceId);
        if (own && writers.length == 0) return List.of();
        return rows.page(workspaceId, after, writers, own).stream()
                .map(row -> new Copy(stored(workspaceId, row), row.getRequestKey(), List.of(row.getMembers())))
                .toList();
    }

    /** The replacement has already been published. Move references and destroy the old key in one commit. */
    public void redact(long workspaceId, UUID id, @Nullable UUID replacement) {
        bind(workspaceId);
        var family = rows.family(workspaceId, id);
        for (var trace : rows.owners(workspaceId, id, "TRACE")) {
            retireDetails(workspaceId, List.of(trace));
            release(workspaceId, "TRACE", trace);
        }
        if (replacement != null) {
            if (replacement.equals(id) || rows.retain(workspaceId, replacement) != 1) throw new SecurityException();
            if (rows.move(workspaceId, id, replacement) == 0) rows.unreferenced(workspaceId, new UUID[] {replacement});
        }
        retire(workspaceId, family, Reason.WITHDRAWN);
    }
}
