package de.tum.cit.aet.hephaestus.practices.version;

/** Which workflow package checks a practice version, and under which key the package holds the practice. */
public record WorkflowPin(long workflowVersionId, String practiceKey) {}
