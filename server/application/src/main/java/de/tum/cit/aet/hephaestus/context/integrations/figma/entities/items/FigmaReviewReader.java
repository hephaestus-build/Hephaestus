package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CaptureRefusedException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest.Proof;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.BoardElementsAdapter;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.BoardReviewGate;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedContents;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionFacts;
import de.tum.cit.aet.hephaestus.context.evidence.submission.document.NumberedElement;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
        if ((!access.ownerKind().equals("review") && !access.ownerKind().equals("run"))
                || !access.audience().equals("BOARD")
                || access.accountId() <= 0
                || item.workspaceId() != access.workspaceId()
                || !item.kind().isCapturedWork()
                || item.connectionId() != null) return Optional.empty();
        UUID id;
        try {
            id = UUID.fromString(revision);
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
        if (!id.toString().equals(revision)) return Optional.empty();
        var board = versions.boardId(item).orElse(null);
        if (board == null) return Optional.empty();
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
        var entries = content.elements().stream()
                .map(element -> entry(element, revision))
                .toList();
        var omissions = new ArrayList<String>();
        if (content.extent() == CapturedExtent.PART_OF_PAGE)
            omissions.add(content.extent().name());
        for (var limitation : content.limitations()) omissions.add(limitation.code());
        return new Section("record", omissions.isEmpty() ? "complete" : "partial", entries, omissions);
    }

    private static Entry entry(NumberedElement element, String revision) {
        return new Entry(
                element.element().id(),
                revision,
                BoardElementsAdapter.CITED_PATH,
                element.text(),
                null,
                null,
                null,
                List.of(),
                SourceKind.BOARD_ELEMENTS,
                null,
                // A board shows at most a display name. Its sender is an account, which the proof carries.
                List.of());
    }
}
