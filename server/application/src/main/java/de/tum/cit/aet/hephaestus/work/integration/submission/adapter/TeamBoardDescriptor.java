package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.work.integration.core.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.AboutRole;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * A FigJam board or Figma design, as the project team previewed and submitted it (ADR 0165).
 * A member requests its review. It names no person, so its
 * results belong to the team, and it has no copy on the work or on a practice page: team feedback reaches the team.
 */
@Component
public class TeamBoardDescriptor implements ItemDescriptor {
    public static final ItemKind BOARD = new ItemKind("team.board");

    @Override
    public ItemKind kind() {
        return BOARD;
    }

    @Override
    public String displayName() {
        return "Team board";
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
        // The team submits the board and its supporting files together.
        return new ItemEvidence(
                "contracts/items/team/board.schema.json", TeamItemSource.ELEMENTS, Set.of(TeamItemSource.SUPPORTING));
    }

    @Override
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(
                List.of(
                        new ReviewLimitation(
                                "LIVE_WORK_NOT_OBSERVED",
                                "The review reads the version that the team submitted, not the work in its tool now."),
                        new ReviewLimitation(
                                "AUTHORSHIP_NOT_OBSERVED",
                                "The submitted version does not show which member made which part of the work.")),
                List.of(),
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of());
    }
}
