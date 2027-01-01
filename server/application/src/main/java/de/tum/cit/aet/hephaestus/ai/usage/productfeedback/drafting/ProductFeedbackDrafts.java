package de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The report state that a draft run drives. The filing owns the prompt, answer and trust decisions. */
public interface ProductFeedbackDrafts {

    /** Each generation of a report has its own subject. Its key is the id of the run. */
    record Subject(UUID feedbackId, int generation) {
        public String key() {
            return "draft:" + feedbackId + ":" + generation;
        }

        public static Subject fromKey(String key) {
            String[] fields = key.split(":", -1);
            if (fields.length != 3 || !fields[0].equals("draft"))
                throw new IllegalArgumentException("Invalid report draft subject");
            return new Subject(UUID.fromString(fields[1]), Integer.parseInt(fields[2]));
        }
    }

    interface Queue {
        /** Starts the draft after this transaction commits. */
        void enqueue(Subject subject);

        /** Ends the run after this transaction commits, and removes the text that it holds. */
        void erase(Subject subject);
    }

    /** The reporter's organization for an authenticated draft callback, before the organization is bound. */
    Optional<Long> organization(UUID feedbackId);

    /** Takes the filing lock before a run lock. */
    void lock(Subject subject);

    /** Marks the report as drafting if it still waits for this generation. */
    boolean claimed(Subject subject);

    /** Marks a held report generation as waiting for model capacity. */
    void deferred(Subject subject);

    /** The generations that still wait although their deadline passed, at most 100. */
    List<Subject> expired();

    /** Records the result when this is still the generation that waits. */
    void ended(Subject subject, @Nullable String answer, String reason);
}
