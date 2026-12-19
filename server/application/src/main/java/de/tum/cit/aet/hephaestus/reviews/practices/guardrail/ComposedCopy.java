package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A copy on the work as the composer proposes it.
 *
 * @param parts the texts in the order that a reader meets them: the summary first, then the notes
 * @param statements what the copy says about an outcome or a delivery, which the server renders from its rows
 */
public record ComposedCopy(List<Part> parts, List<Statement> statements) {
    public ComposedCopy {
        parts = List.copyOf(parts);
        statements = List.copyOf(statements);
    }

    /**
     * One text of the copy.
     *
     * @param cites the problems that the text states, in the order that it states them
     * @param text the model's Markdown
     */
    public record Part(List<UUID> cites, String text) {
        public Part {
            cites = List.copyOf(cites);
        }
    }

    /** A fact that the copy states and the server checks against its rows. */
    public sealed interface Statement {
        /** The copy states that a result has this outcome. */
        record Outcome(UUID resultId, ResultOutcome outcome) implements Statement {
            public Outcome {
                Objects.requireNonNull(resultId);
                Objects.requireNonNull(outcome);
            }
        }

        /** The copy states that an earlier copy of Hephaestus on this work is in this state. */
        record Delivery(UUID copyId, FeedbackCopyState state) implements Statement {
            public Delivery {
                Objects.requireNonNull(copyId);
                Objects.requireNonNull(state);
            }
        }
    }
}
