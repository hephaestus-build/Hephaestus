package de.tum.cit.aet.hephaestus.platform.audit.spi;

public enum ConfigAuditEntityType {
    PROVIDER_RESOURCE_RELEASE,
    PRACTICE_REVIEW_SETTINGS,
    /** Whether Hephaestus takes part in conversations, for the workspace or for one connection. */
    MENTORING_SETTINGS,
    /** Which model, with what limits, runs practice reviews / the conversation for a workspace. */
    MODEL_ASSIGNMENT,
    /**
     * A contributor's role or roster visibility: admin-initiated changes, plus role changes org
     * sync applies (actor {@code SYSTEM}). Memberships org sync itself creates or removes are
     * excluded as roster churn that would bury the admin-initiated rows.
     */
    WORKSPACE_ROLE,
    ACTIVITY_AUTOMATION,
    WORKSPACE_FEATURES,
    /**
     * A Mentoring Plan. A row says how many people the plan names and whether it has a contact, never who.
     */
    MENTORING_PLAN,
    /** Whether a GitLab workspace follows every project of its group or only the ones it monitors. */
    PROJECT_SELECTION,
    /** Whether people from a connection can join the workspace. Its entity is the connection. */
    MEMBER_CONNECTION,
    /** Which connection reviews and writes in a repository that several reach. Its entity is the repository. */
    REPOSITORY_CONNECTION,
    /**
     * The removal of the work that a workspace kept from a stopped GitLab project. Its entity is the GitLab project ID:
     * a path can hold a person's login, and these rows outlive the workspace.
     */
    STOPPED_PROJECT_WORK,
    WORKSPACE_STATUS,
    /** Workspace invitation links and SCM token rotation. Neither secret is recorded. */
    WORKSPACE_TOKEN,
    WORKSPACE_VISIBILITY,
    /** The workspace's own support resources, which replace the instance's in that workspace. */
    WORKSPACE_SUPPORT_RESOURCES,

    PRACTICE_USAGE,
    /** A practice's review definition, excluding its active state and catalog placement. */
    PRACTICE_DEFINITION,
    PRACTICE_GROUP,
    /** An outcome, activity or resource: its words in use, its state, its look and its links. Never a draft. */
    LEARNING_ENTRY,
    /** What the instance offers to its workspaces under one key. */
    LEARNING_CATALOG_ENTRY,

    /** A workspace's monthly cap on HOST-funded LLM spend. Set by instance admins. */
    WORKSPACE_INSTANCE_LLM_BUDGET,
    /** A workspace's own cap on spend through its own connected provider. Set by its own admins. */
    WORKSPACE_OWN_PROVIDER_LLM_BUDGET,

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
    /** Whether a Workflow is on, and which events start it. Its entity is the key of the Workflow. */
    REVIEW_WORKFLOW,

    /**
     * A workspace admin's request to read back on-work feedback whose delivery outcome stayed unknown: who asked, and
     * when. The readback never creates a provider copy.
     */
    FEEDBACK_DELIVERY_RECHECK,

    WORKSPACE_LLM_CONNECTION,
    /** A model on a workspace's own BYO connection, including its inline price and enablement. */
    WORKSPACE_LLM_MODEL
}
