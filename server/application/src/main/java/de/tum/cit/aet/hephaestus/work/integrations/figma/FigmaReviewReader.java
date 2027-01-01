package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.work.spi.CaptureRefusedException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest.Proof;
import de.tum.cit.aet.hephaestus.work.submission.adapter.BoardElementsAdapter;
import de.tum.cit.aet.hephaestus.work.submission.adapter.CapturedWorkSource;
import de.tum.cit.aet.hephaestus.work.submission.capture.BoardReviewGate;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedContents;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedVersionFacts;
import de.tum.cit.aet.hephaestus.work.submission.document.NumberedElement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The runtime binds the review and its generation to the item and revision. A board review has no editor grant. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FigmaReviewReader implements SourceOperationManifest.Reader {
    private final CapturedVersionFacts versions;
    private final CapturedContents contents;
    private final BoardReviewGate gate;

    @Override
    public Optional<Proof> authorize(Access access, ItemRef item, String revision) {
        return admitted(access, item, revision)
                .flatMap(version -> contents.expiry(access.workspaceId(), version)
                        .map(expiry -> {
                            var sender = SourceDependencies.boardSender(
                                    access.workspaceId(), version.workId(), version.accountId());
                            // A review pins the submission and its run rechecks the same grant.
                            var grant = new CanonicalDigest()
                                    .add(sender)
                                    .add(Long.toString(item.itemId()))
                                    .add(revision)
                                    .add(Long.toString(access.generation()))
                                    .hex();
                            return new Proof(expiry, List.of(sender, grant), List.of(version.accountId()));
                        }));
    }

    @Override
    public List<Section> read(Access access, ItemSnapshot pinned) {
        if (!access.ownerKind().equals("review")
                || pinned.integration() != null
                || pinned.version().baseVersion() != null) return List.of();
        String revision = pinned.version().value();
        return admitted(access, pinned.item(), revision)
                .flatMap(version -> contents.read(access.workspaceId(), version))
                .filter(content -> !content.elements().isEmpty())
                .map(content -> List.of(section(content, revision)))
                .orElse(List.of());
    }

    private Optional<CapturedVersionFacts.Fact> admitted(Access access, ItemRef item, String revision) {
        Long board = item.submissionId();
        if ((!access.ownerKind().equals("review") && !access.ownerKind().equals("run"))
                || !access.audience().equals("BOARD")
                || access.accountId() <= 0
                || item.workspaceId() != access.workspaceId()
                || !item.kind().isCapturedWork()
                || item.connectionId() != null
                || item.parentId() != null
                || board == null) return Optional.empty();
        UUID id;
        try {
            id = UUID.fromString(revision);
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
        if (!id.toString().equals(revision)) return Optional.empty();
        var fact = versions.ofVersions(access.workspaceId(), List.of(id), CapturedVersionFacts.Lock.NONE).stream()
                .filter(row -> row.available()
                        && row.versionId().equals(id)
                        && row.workId() == board
                        && row.kind().equals(item.kind().value())
                        && row.accountId() == access.accountId())
                .findFirst();
        if (fact.isEmpty()) return Optional.empty();
        try {
            gate.require(access.workspaceId(), access.accountId());
        } catch (CaptureRefusedException denied) {
            return Optional.empty();
        }
        return fact;
    }

    private static Section section(CapturedContents.Content content, String revision) {
        // Keep one entry and the staged line numbers. A citation resolves to the same element on both paths.
        var text = content.elements().stream().map(NumberedElement::text).collect(Collectors.joining("\n", "", "\n"));
        var kind = CapturedWorkSource.ELEMENTS;
        var entry = new Entry(
                kind.value() + "/" + revision,
                revision,
                BoardElementsAdapter.CITED_PATH,
                text,
                null,
                null,
                null,
                List.of(),
                kind,
                null,
                // A board shows at most a display name. Its sender is an account, which the proof carries.
                List.of());
        var omissions = new ArrayList<String>();
        if (content.extent() == CapturedExtent.PART_OF_PAGE)
            omissions.add(content.extent().name());
        for (var limitation : content.limitations()) omissions.add(limitation.code());
        return new Section("record", omissions.isEmpty() ? "complete" : "partial", List.of(entry), omissions);
    }
}
