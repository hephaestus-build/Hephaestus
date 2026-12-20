package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Whether the rows that the answer to a member's team question rests on still read as its call read them. Only the
 * team seal's package reads a team review's sealed rows (ADR 0165), so it implements this check; the runtime gets a
 * yes or a no and never a row.
 */
public interface TeamQuestionBasis {
    /**
     * @param asked the question that the request answers, as its source names it
     * @param sources the rows that the answer rests on, by kind
     */
    boolean current(ReviewScope.Team team, TeamQuestionRef asked, Map<TeamMessageSourceKind, Set<UUID>> sources);
}
