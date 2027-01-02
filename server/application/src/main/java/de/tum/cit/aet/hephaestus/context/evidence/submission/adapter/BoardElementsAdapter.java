package de.tum.cit.aet.hephaestus.context.evidence.submission.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardElements;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedContents;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionFacts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BoardElementsAdapter implements BoardElements {
    /** The path that a citation names: where the text is staged, without the {@code inputs/} of the sandbox. */
    public static final String CITED_PATH =
            CapturedWorkSource.SNAPSHOT_PREFIX.substring("inputs/".length()) + CapturedWorkSource.SNAPSHOT_KEY + ".txt";

    private final CapturedWorkSource source;
    private final CapturedVersionFacts captures;
    private final CapturedContents contents;

    @Override
    public Set<ItemKind> kinds() {
        return source.kinds();
    }

    @Override
    public boolean supports(ItemRef item) {
        return source.supports(item);
    }

    @Override
    public List<ElementSpan> elements(long workspaceId, long boardId, ItemKind kind, UUID versionId) {
        return captures.ofVersions(workspaceId, List.of(versionId), CapturedVersionFacts.Lock.NONE).stream()
                .filter(fact -> fact.available()
                        && fact.workId() == boardId
                        && fact.kind().equals(kind.value()))
                .flatMap(fact -> contents.read(workspaceId, fact).stream())
                .flatMap(content -> content.elements().stream())
                .map(numbered -> new ElementSpan(
                        numbered.element().id(),
                        numbered.element().kind(),
                        numbered.element().label(),
                        numbered.firstLine(),
                        numbered.lastLine()))
                .toList();
    }

    @Override
    public Optional<String> snapshotKey(String cited, String path) {
        return cited.equals(SourceKind.BOARD_ELEMENTS.value()) && path.equals(CITED_PATH)
                ? Optional.of(CapturedWorkSource.SNAPSHOT_KEY)
                : Optional.empty();
    }
}
