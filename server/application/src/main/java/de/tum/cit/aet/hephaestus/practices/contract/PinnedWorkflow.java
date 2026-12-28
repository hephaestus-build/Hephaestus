package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The workflow package that a practice version names, and the key of the practice inside it. A package never changes, so
 * its digest stands for all of its files.
 */
public record PinnedWorkflow(String practiceKey, Workflow workflow) {
    /**
     * @param digest the SHA-256 of the files, in hex
     * @param runsTogether whether one run checks all chosen practices of the package; if not, each gets its own run
     * @param steps every step that the package can start
     * @param modelPurposes for each practice key, the purposes that need a model; empty if none does
     */
    public record Workflow(
            long id,
            String key,
            int version,
            String name,
            String digest,
            boolean runsTogether,
            List<Step> steps,
            Map<String, List<String>> modelPurposes,
            @Nullable WorkflowContentDTO content) {
        public Workflow(
                long id,
                String key,
                int version,
                String name,
                String digest,
                boolean runsTogether,
                List<Step> steps,
                Map<String, List<String>> modelPurposes) {
            this(id, key, version, name, digest, runsTogether, steps, modelPurposes, null);
        }

        public Workflow {
            steps = List.copyOf(steps);
            modelPurposes = Map.copyOf(modelPurposes);
        }
    }

    /** @param label what a person reads for the step, such as "Reading the linked issue" */
    public record Step(String name, String label, String kind) {}
}
