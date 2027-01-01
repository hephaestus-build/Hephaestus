package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

/** Who may open one feature of a project: nobody, everyone who sees the project, or only its members. */
public enum ProjectFeatureAccess {
    DISABLED,
    ENABLED,
    PRIVATE,
}
