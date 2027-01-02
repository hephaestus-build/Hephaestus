package de.tum.cit.aet.hephaestus.mentoring.conversations.spi;

import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The recurring feedback that Hephaestus can write for a person now, and the place that keeps its text. */
public interface RecurringFeedbackTexts {

    /** What can be written now. The one with the newest problem comes first. Asks the tools of the work. */
    List<Due> due(long workspace, long account);

    /**
     * Saves the text once, or says why not. Repeating the same request has no effect. Asks the tools of the work.
     *
     * @param looked what the writer had looked at before it wrote the text, by the {@link Looked names} of a look; null
     *     when nobody can say
     */
    Optional<String> save(long workspace, long account, UUID id, Text text, @Nullable Set<String> looked);

    /**
     * Deletes the feedback of everybody in the workspace whose writer had looked at one of these, or at what nobody can
     * name.
     *
     * @param looked the {@link Looked names} of what is gone
     */
    void forget(long workspace, Set<String> looked);

    /**
     * @param id names this text by the answers that it rests on, so other answers make it another one
     * @param name what the page calls the card
     * @param work newest first
     */
    record Due(UUID id, String name, String question, List<Work> work) {
        public Due {
            work = List.copyOf(work);
        }
    }

    /** @param name the neutral name that a model may read, or null when the work has none */
    record Work(long item, @Nullable String name, Instant at, String answer, List<String> statements) {
        public Work {
            statements = List.copyOf(statements);
        }
    }

    /** What the person reads. */
    record Text(String headline, String text, String nextStep) {}
}
