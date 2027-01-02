package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings.Found;
import java.util.List;
import java.util.UUID;

/** Findings of a board review as their reader returns them, with no database. */
public final class BoardPacketFixtures {
    private BoardPacketFixtures() {}

    public static Found problem(String statement, UUID boardVersion, String... quotes) {
        return problem(statement, "Explanation of " + statement, boardVersion, quotes);
    }

    static Found problem(String statement, String explanation, UUID boardVersion, String... quotes) {
        return new Found(UUID.randomUUID(), boardVersion, false, "MINOR", statement, explanation, List.of(quotes));
    }

    public static Found strength(String statement, UUID boardVersion, String... quotes) {
        return new Found(UUID.randomUUID(), boardVersion, true, null, statement, null, List.of(quotes));
    }
}
