package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.StepDetails;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class StepDetailService implements StepDetails {
    private final EvidenceService evidence;
    private final ArtifactIndex index;
    private final PersonDataCopyFence fence;
    private final Clock clock;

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
        if (bytes.length == 0 || bytes.length > ObjectKey.CAPACITY) throw EvidenceQuery.invalid();
        var request =
                new CanonicalDigest().add(part.digest()).addInt(part.parts()).add(part.text());
        for (var text : continued) request.add(text.runId().toString()).add(text.id());
        String input = request.hex();
        try (var _ = fence.capture()) {
            var source = evidence.pinned(access, reviewId, runId, pin);
            var origin = Objects.requireNonNull(source.metadata());
            var store = evidence.storage();
            String key = EvidenceKeys.detailKey(runId, part.id(), part.part());
            var existing = index.find(workspace, key);
            UUID id = existing.map(ArtifactIndex.Stored::id).orElseGet(UUID::randomUUID);
            ArtifactIndex.Metadata metadata;
            if (existing.isPresent()) {
                metadata = existing.orElseThrow().metadata();
                if (metadata == null) throw new IllegalArgumentException("gone");
                if (!input.equals(metadata.requestDigest())) throw new IllegalArgumentException("conflict");
                if (existing.orElseThrow().state().equals("ready")) {
                    retain(workspace, reviewId, id, input);
                    return;
                }
            } else {
                var accounts = new HashSet<>(origin.accounts());
                var dependencies = new TreeSet<>(origin.dependencies());
                var inputs = new TreeSet<>(index.opened(
                        workspace, access.savedCase() == null ? "TRACE" : "CASE", access.evidenceOwner(reviewId)));
                for (var text : continued(workspace, continued)) {
                    var earlier = Objects.requireNonNull(text.metadata());
                    inputs.addAll(inputs(earlier));
                    accounts.addAll(earlier.accounts());
                    dependencies.addAll(earlier.dependencies());
                }
                if (access.accountId() > 0) accounts.add(access.accountId());
                var reference = EvidenceService.JSON
                        .createObjectNode()
                        .put("id", part.id())
                        .put("digest", part.digest())
                        .put("parts", part.parts());
                reference.set("inputs", EvidenceService.JSON.valueToTree(inputs));
                metadata = new ArtifactIndex.Metadata(
                        input,
                        ArtifactIndex.DETAIL,
                        reference,
                        bytes.length,
                        accounts.stream().sorted().toList(),
                        List.copyOf(dependencies),
                        reviewId);
                if (!index.begin(workspace, key, id, null, metadata)) throw new IllegalStateException("Detail pending");
            }
            var origins = new ArrayList<>(List.of(source.id()));
            for (var text : continued(workspace, continued)) origins.add(text.id());
            origins.addAll(inputs(metadata));
            index.addPeopleOf(workspace, id, origins);
            // The reply of an earlier PUT can be lost after the bucket stored the object.
            var recovered = store.recover(workspace, id);
            String version;
            if (recovered.isPresent()) {
                version = recovered.get();
                var kept = metadata.key().get(store, workspace, id, version, metadata.bytes());
                if (!Arrays.equals(kept, bytes)) throw new IllegalStateException("Conflicting detail");
            } else {
                version = metadata.key().put(store, workspace, id, bytes);
            }
            evidence.check(access, origin);
            // A source can be removed during the PUT. Its removal reaches this row only after `begin`.
            continued(workspace, continued);
            // The engine repeats a request that takes long. The other request can have published the same text
            // meanwhile.
            if (!index.publish(workspace, id, version) && !published(workspace, key, input))
                throw new SecurityException();
            retain(workspace, reviewId, id, input);
        }
    }

    private void retain(long workspace, UUID review, UUID id, String input) {
        index.recordRead(
                workspace,
                id,
                "TRACE",
                review,
                input,
                EvidenceService.JSON.createObjectNode().put("address", id.toString()),
                null);
    }

    private static Set<UUID> inputs(ArtifactIndex.Metadata metadata) {
        var result = new HashSet<UUID>();
        for (var input : metadata.pin().path("inputs")) result.add(UUID.fromString(input.asString()));
        return result;
    }

    private boolean published(long workspace, String key, String input) {
        return index.find(workspace, key)
                .filter(row -> row.state().equals("ready"))
                .map(ArtifactIndex.Stored::metadata)
                .filter(metadata -> input.equals(metadata.requestDigest()))
                .isPresent();
    }

    /** The first part of each text. All parts of a text carry the same people and sources. */
    private List<ArtifactIndex.Stored> continued(long workspace, List<KeptDetail> texts) {
        return texts.stream()
                .map(text -> index.find(workspace, EvidenceKeys.detailKey(text.runId(), text.id(), 1))
                        .filter(ArtifactIndex.Stored::retained)
                        .filter(row -> row.metadata() != null && row.state().equals("ready"))
                        .filter(row -> !row.expired(clock.instant()))
                        .orElseThrow(() -> new IllegalArgumentException("gone")))
                .toList();
    }

    @Override
    public Detail detail(
            PinnedSources.Access access,
            UUID reviewId,
            UUID runId,
            JsonNode pin,
            String id,
            String digest,
            long viewer) {
        long workspace = access.workspaceId();
        try (var _ = fence.capture()) {
            evidence.pinned(access, reviewId, runId, pin);
            var checked = new HashSet<UUID>();
            var text = new StringBuilder();
            int parts = 1;
            for (int part = 1; part <= parts; part++) {
                var row = index.find(workspace, EvidenceKeys.detailKey(runId, id, part))
                        .orElse(null);
                if (row == null) return new Detail("unavailable", null);
                if (row.state().equals("deleted")) return new Detail("deleted", null);
                if (row.expiredForRead(clock.instant())) return new Detail("expired", null);
                var metadata = row.metadata();
                String version = row.version();
                if (metadata == null
                        || version == null
                        || !row.state().equals("ready")
                        || !digest.equals(metadata.pin().path("digest").asString("")))
                    return new Detail("unavailable", null);
                var added = inputs(metadata);
                added.removeAll(checked);
                evidence.checkInputs(access, reviewId, pin, viewer, added);
                checked.addAll(added);
                parts = metadata.pin().path("parts").asInt();
                text.append(new String(
                        metadata.key().get(evidence.storage(), workspace, row.id(), version, metadata.bytes()),
                        StandardCharsets.UTF_8));
            }
            String value = text.toString();
            if (!CanonicalDigest.sha256Hex(value).equals(digest)) return new Detail("unavailable", null);
            evidence.pinned(access, reviewId, runId, pin);
            evidence.checkInputs(access, reviewId, pin, viewer, checked);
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
            index.find(workspaceId, EvidenceKeys.detailKey(runId, id, 1))
                    .map(ArtifactIndex.Stored::metadata)
                    .ifPresent(first -> {
                        int parts = first.pin().path("parts").asInt();
                        for (int part = 1; part <= parts; part++) requests.add(EvidenceKeys.detailKey(runId, id, part));
                    });
        }
        if (!requests.isEmpty()) index.retireRequests(workspaceId, requests);
    }
}
