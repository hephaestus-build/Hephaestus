package de.tum.cit.aet.hephaestus.accounts.audit.spi;

import java.util.List;

/** Enum values must match the database CHECK; retained append-only audit rows still require removed resource kinds. */
public enum ConfigAuditEntityType {
    PROVIDER_RESOURCE_RELEASE,
    PRACTICE_REVIEW_SETTINGS,
    /** Which model, with what limits, runs practice reviews / the conversation for a workspace. */
    MODEL_ASSIGNMENT,
    /** Historical only — an earlier spelling of {@link #MODEL_ASSIGNMENT}. */
    AGENT_BINDING,
    /** Historical only — an earlier spelling of {@link #MODEL_ASSIGNMENT}. */
    AGENT_CONFIG,
    /** Historical only — an earlier spelling of {@link #MODEL_ASSIGNMENT}. */
    AI_CONFIG_BINDING,
    /**
     * A contributor's role or roster visibility: admin-initiated changes, plus role changes org
     * sync applies (actor {@code SYSTEM}). Memberships org sync itself creates or removes are
     * excluded as roster churn that would bury the admin-initiated rows.
     */
    WORKSPACE_ROLE,
    ACTIVITY_AUTOMATION,
    WORKSPACE_FEATURES,
    WORKSPACE_NAME,
    /**
     * A Mentoring Plan. A row says how many people the plan names and whether it has a contact, never who.
     */
    MENTORING_PLAN,
    /**
     * A project team that a workspace admin created or removed, whose members they changed, or whose review setup they
     * offered or withdrew.
     */
    TEAM_PROJECT,
    /** A workspace's default project end, which ends the time its project teams' submitted work is kept. */
    TEAM_WORK_RETENTION,
    /** One team project's work end, inside the workspace's default project end. Its entity is the team project. */
    TEAM_PROJECT_WORK_END,
    /** Whether a GitLab workspace follows every project of its group or only the ones it monitors. */
    PROJECT_SELECTION,
    /**
     * The removal of the work that a workspace kept from a stopped GitLab project. Its entity is the GitLab project ID:
     * a path can hold a person's login, and these rows outlive the workspace.
     */
    STOPPED_PROJECT_WORK,
    WORKSPACE_STATUS,
    /** The workspace's stored SCM access token (rotation only — the value is never recorded). */
    WORKSPACE_TOKEN,
    WORKSPACE_VISIBILITY,
    /** The workspace's own support resources, which replace the instance's in that workspace. */
    WORKSPACE_SUPPORT_RESOURCES,

    /** Historical only — the earlier spelling of {@link #PRACTICE_USAGE}. */
    PRACTICE_ACTIVE,
    PRACTICE_USAGE,
    /** A practice's review definition, excluding its active state and catalog placement. */
    PRACTICE_DEFINITION,
    PRACTICE_GROUP,
    /** Historical only: the repository that held a workspace's practice folders. No write records it now (ADR 0199). */
    PRACTICE_REPOSITORY,
    CATALOG_PRACTICE,
    CATALOG_GROUP,

    /** A workspace's monthly cap on HOST-funded LLM spend. Set by instance admins. */
    WORKSPACE_INSTANCE_LLM_BUDGET,
    /** A workspace's own cap on spend through its own connected provider. Set by its own admins. */
    WORKSPACE_OWN_PROVIDER_LLM_BUDGET,
    /** Historical only — the earlier spelling of {@link #WORKSPACE_INSTANCE_LLM_BUDGET}. */
    WORKSPACE_LLM_BUDGET,
    /** Historical only — the earlier spelling of {@link #WORKSPACE_OWN_PROVIDER_LLM_BUDGET}. */
    WORKSPACE_BYO_LLM_BUDGET,

    /**
     * A review batch, which can commit a month's LLM budget in a single request; who authorised it
     * must be answerable from the record.
     */
    REVIEW_BATCH,

    /**
     * A review schedule: a standing instruction to review recent work on a cadence — authorised
     * once, spends every night.
     */
    REVIEW_SCHEDULE,

    /**
     * A workspace admin's request to read back on-work feedback whose delivery outcome stayed unknown: who asked, and
     * when. The readback never creates a provider copy.
     */
    FEEDBACK_DELIVERY_RECHECK,

    WORKSPACE_LLM_CONNECTION,
    /** A model on a workspace's own BYO connection, including its inline price and enablement. */
    WORKSPACE_LLM_MODEL;

    /**
     * Every spelling a row of this type can be stored under: its own name, then the earlier names. The
     * trail is append-only, so rows keep the spelling they were written under; a filter on this type
     * must match them all. {@code PRACTICE_AREA} and {@code CATALOG_PRACTICE_AREA} are not constants
     * because nothing writes them any more.
     */
    public List<String> storedSpellings() {
        return switch (this) {
            case MODEL_ASSIGNMENT -> List.of(name(), "AGENT_BINDING", "AGENT_CONFIG", "AI_CONFIG_BINDING");
            case PRACTICE_USAGE -> List.of(name(), "PRACTICE_ACTIVE");
            case WORKSPACE_INSTANCE_LLM_BUDGET -> List.of(name(), "WORKSPACE_LLM_BUDGET");
            case WORKSPACE_OWN_PROVIDER_LLM_BUDGET -> List.of(name(), "WORKSPACE_BYO_LLM_BUDGET");
            case PRACTICE_GROUP -> List.of(name(), "PRACTICE_AREA");
            case CATALOG_GROUP -> List.of(name(), "CATALOG_PRACTICE_AREA");
            default -> List.of(name());
        };
    }
}
