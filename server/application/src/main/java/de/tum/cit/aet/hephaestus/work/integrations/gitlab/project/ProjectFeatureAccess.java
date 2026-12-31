package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

/** Who may open one feature of a project: nobody, everyone who sees the project, or only its members. */
public enum ProjectFeatureAccess {
    DISABLED,
    ENABLED,
    PRIVATE,
}
