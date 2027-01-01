package de.tum.cit.aet.hephaestus.context.evidence.submission.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * A FigJam board as a member sent it for a review (ADR 0165). Everybody who opened the board reads its reviews. It has no role: its results name no person, because the board can hold other people's notes.
 */
@Component
public class CapturedBoardDescriptor implements ItemDescriptor {
    public static final ItemKind BOARD = new ItemKind(ItemKind.CAPTURED_BOARD);
    public static final ReviewPart CONTENT = new ReviewPart(
            SourceKind.DESIGN_CONTENT,
            "content",
            "Design in reading order",
            false,
            ReviewPart.TEXT,
            Set.of(SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY),
            Optional.empty(),
            false);

    @Override
    public ItemKind kind() {
        return BOARD;
    }

    @Override
    public WorkWords words() {
        return new WorkWords("Board", new Words("board", "boards"), new Words("section", "sections"));
    }

    @Override
    public List<ItemEventDefinition> events() {
        return List.of();
    }

    @Override
    public Set<AboutRole> roles() {
        return Set.of();
    }

    @Override
    public Set<CopyCapability> copyCapabilities() {
        return Set.of();
    }

    @Override
    public boolean reviewable() {
        return true;
    }

    @Override
    public ItemEvidence evidence() {
        return new ItemEvidence("contracts/items/design/board.schema.json", SourceKind.BOARD_ELEMENTS, Set.of());
    }

    @Override
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(
                List.of(
                        new ReviewLimitation(
                                "LIVE_WORK_NOT_OBSERVED",
                                "The review reads the board as a member sent it, not the board in its tool now."),
                        new ReviewLimitation(
                                "AUTHORSHIP_NOT_OBSERVED", "The board does not show who made which part of it.")),
                List.of(),
                Set.of(),
                Set.of());
    }

    @Override
    public List<ReviewPart> reviewParts() {
        return List.of(
                CONTENT,
                new ReviewPart(
                        SourceKind.BOARD_ELEMENTS,
                        "record",
                        "Captured work",
                        false,
                        ReviewPart.TEXT,
                        Set.of(SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY),
                        Optional.empty(),
                        false));
    }
}
