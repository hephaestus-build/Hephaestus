package de.tum.cit.aet.hephaestus.context.evidence.submission.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReadRule;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmissionPins;
import de.tum.cit.aet.hephaestus.context.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionFacts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The source of the boards that members sent, as this server stores them (ADR 0165). It reads stored rows only, and
 * never the tool that the work came from. A review pins one captured version by its id, and every refusal of a version
 * is {@link ItemCaptureCode#ITEM_REMOVED}.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CapturedWorkSource implements SubmissionPins {
    private static final ItemReadRule READS =
            new ItemReadRule(Map.of(CapturedBoardDescriptor.BOARD, ItemReadRule.Kind.BOARD));

    /** Where the board's text is staged; the path without {@code inputs/} is the one that a citation names. */
    static final String SNAPSHOT_PREFIX = "inputs/context/snapshot/";
    /** The name of the one text and of its key in a citation. */
    static final String SNAPSHOT_KEY = "main";

    private final CapturedVersionFacts facts;

    @Override
    public Set<ItemKind> kinds() {
        return READS.kinds();
    }

    /**
     * Whether the board has this use and still stands. The reader's check decides which person may read it: a member who
     * presents its key.
     */
    @Override
    public boolean permits(ItemRef item, SourceUsePurpose purpose) {
        var refusal = READS.boardRefusal(item, purpose);
        if (refusal.isPresent()) return false;
        Long sourceId = facts.boardId(item).orElse(null);
        if (sourceId == null) return false;
        var standing = facts.ofWorks(item.workspaceId(), List.of(sourceId)).stream()
                .map(CapturedVersionFacts.Fact::kind)
                .collect(Collectors.toSet());
        return READS.decide(new ItemReadRule.Board(item, purpose, standing)).allowed();
    }

    @Override
    public boolean supports(ItemRef item) {
        return READS.shape(item, ItemReadRule.Kind.BOARD).isEmpty();
    }

    /** A fixed label: a title is content, and a label can be read by staff. */
    @Override
    public Map<Long, ItemLabel> labels(long workspaceId, Collection<ItemRef> items) {
        var labels = new LinkedHashMap<Long, ItemLabel>();
        for (var item : items) {
            if (item.workspaceId() == workspaceId && supports(item)) labels.put(item.itemId(), label(item));
        }
        return Map.copyOf(labels);
    }

    @Override
    public ItemSnapshot pin(ItemRef item, @Nullable ItemVersion requested) {
        if (requested == null) throw removed();
        var version = available(item, versionId(requested));
        return new ItemSnapshot(
                item,
                new ItemVersion(version.versionId().toString(), null),
                null,
                Map.of(
                        "sequence",
                        Integer.toString(version.sequence()),
                        "kind",
                        item.kind().value()),
                List.of(),
                label(item));
    }

    private CapturedVersionFacts.Fact available(ItemRef item, UUID versionId) {
        Long sourceId = facts.boardId(item).orElse(null);
        if (!supports(item) || sourceId == null) throw removed();
        return facts.ofVersions(item.workspaceId(), List.of(versionId), CapturedVersionFacts.Lock.NONE).stream()
                .filter(fact -> fact.available()
                        && fact.workId() == sourceId
                        && fact.kind().equals(item.kind().value()))
                .findFirst()
                .orElseThrow(CapturedWorkSource::removed);
    }

    private static ItemLabel label(ItemRef item) {
        return new ItemLabel(item.itemId(), "Board", "Board", "board", null, null, null, null);
    }

    /** A version names its row by the canonical text of its id; any other text names no version. */
    private static UUID versionId(ItemVersion version) {
        UUID id;
        try {
            id = UUID.fromString(version.value());
        } catch (IllegalArgumentException malformed) {
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_REMOVED, "The submitted version is not available", malformed);
        }
        if (!id.toString().equals(version.value()) || version.baseVersion() != null) throw removed();
        return id;
    }

    private static ItemCaptureException removed() {
        return new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "The submitted version is not available");
    }
}
