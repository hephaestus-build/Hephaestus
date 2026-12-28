package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** The workflow packages that practice versions name. A package that belongs to another workspace is missing. */
public interface PracticeWorkflows {
    /**
     * The package of each version, without its files. A version that names none is missing from the answer: the engine
     * checks it from its definition.
     */
    Map<Long, PinnedWorkflow> pinned(long workspaceId, Set<Long> versionIds);

    /** The workflow of each requested practice version, using the release default where the version names none. */
    Map<Long, WorkflowContentDTO> forVersions(long workspaceId, Set<Long> versionIds);

    WorkflowContentDTO defaultWorkflow();

    WorkflowMetaDTO meta(String workflowSource);

    default WorkflowMetaDTO meta(Map<String, String> files) {
        return meta(Objects.requireNonNull(files.get("workflow.ts")));
    }

    boolean needsRewrite(long workspaceId, long practiceVersionId);

    /** The files of one package by path, for the start of a run. Empty for a package that the workspace lacks. */
    Map<String, String> files(long workspaceId, long workflowId);
}
