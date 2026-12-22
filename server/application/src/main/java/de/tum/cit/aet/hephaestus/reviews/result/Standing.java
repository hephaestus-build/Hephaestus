package de.tum.cit.aet.hephaestus.reviews.result;

import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * Where one cited problem stands now: the comparison of the newest lineage row whose problem has the cited problem's
 * identity, and the result that wrote that row. {@code unchained} tells that a newer result of the same practice, item
 * and developer was measured another way than the cited problem's own result, so no row proves anything about now.
 * {@link ProblemStandings#findStanding} gives the rules.
 */
@NamedInterface(name = "result", propagate = false)
public record Standing(UUID problemId, UUID resultId, String comparison, boolean unchained) {}
