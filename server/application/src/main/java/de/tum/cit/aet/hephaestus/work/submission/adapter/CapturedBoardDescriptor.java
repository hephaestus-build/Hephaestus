package de.tum.cit.aet.hephaestus.work.submission.adapter;

import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.work.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * A FigJam board as one member captured it for a private review (ADR 0165). Only that member asks for its review and
 * reads it. It has no role: its results name no person, because the board can hold other people's notes.
 */
@Component
public class CapturedBoardDescriptor implements ItemDescriptor {
    public static final ItemKind BOARD = new ItemKind(ItemKind.CAPTURED_BOARD);

    @Override
    public ItemKind kind() {
        return BOARD;
    }

    @Override
    public WorkWords words() {
        return new WorkWords(new Words("captured board", "captured boards"), new Words("section", "sections"));
    }

    @Override
    public String displayName() {
        return "Captured board";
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
    public Set<ItemKind> memberKinds() {
        return Set.of();
    }

    @Override
    public ItemEvidence evidence() {
        return new ItemEvidence("contracts/items/team/board.schema.json", CapturedWorkSource.ELEMENTS, Set.of());
    }

    @Override
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(
                List.of(
                        new ReviewLimitation(
                                "LIVE_WORK_NOT_OBSERVED",
                                "The review reads the board as the member captured it, not the board in its tool now."),
                        new ReviewLimitation(
                                "AUTHORSHIP_NOT_OBSERVED",
                                "The captured board does not show who made which part of it.")),
                List.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                // A trial shows the work to an admin, and only its requester may read a private review.
                false);
    }
}
