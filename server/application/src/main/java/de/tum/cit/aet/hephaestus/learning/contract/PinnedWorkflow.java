package de.tum.cit.aet.hephaestus.learning.contract;

/** The immutable workflow version that a practice names. */
public record PinnedWorkflow(String practiceKey, Workflow workflow) {
    public record Workflow(long id, String key, int version, String name, String digest, WorkflowContentDTO content) {}
}
