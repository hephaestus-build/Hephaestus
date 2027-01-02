package de.tum.cit.aet.hephaestus.reviews.workflows.contract;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What the questions of the workflows say, word for word, at one version. A published version never changes. The
 * caller holds a transaction of the workspace.
 */
public interface CriterionVersions {

    /** By the id of the version. One that this workspace does not have is absent. */
    Map<Long, CriterionVersion> byId(long workspaceId, Set<Long> versionIds);

    /** In the order in which the workflow asks them. */
    List<CriterionVersion> ofWorkflow(long workspaceId, long workflowVersionId);

    /**
     * @param criterionId the same for all versions of the question
     * @param key its name in the workflow, as the newest workflow version with these words has it
     * @param subjectType the part of the work that each answer is about, or null for the whole item
     * @param options in their order. Empty for a measurement
     * @param basisVersionIds the versions of the learning entries that it rests on, in their order
     * @param current whether the workflow in use asks these words
     */
    record CriterionVersion(
            long id,
            long criterionId,
            String workflowKey,
            String key,
            int number,
            String question,
            @Nullable String expectation,
            @Nullable String appliesWhen,
            @Nullable String subjectType,
            @Nullable String requirementType,
            AnswerForm form,
            @Nullable String unit,
            List<Option> options,
            List<Long> basisVersionIds,
            boolean current) {
        public CriterionVersion {
            options = List.copyOf(options);
            basisVersionIds = List.copyOf(basisVersionIds);
        }
    }

    record Option(
            String key,
            String label,
            String description,
            @Nullable String interpretation) {}
}
