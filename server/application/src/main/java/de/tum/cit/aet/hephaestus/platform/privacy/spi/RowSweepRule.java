package de.tum.cit.aet.hephaestus.platform.privacy.spi;

/**
 * The closed rules by which the owner function {@code person_row_sweep} changes or deletes rows across owners: the
 * registry that the function's branches must match, each with the work item that owns it and the tables it reads or
 * changes. A new rule adds its branch to the function in the same change set and its constant here.
 */
public enum RowSweepRule {
    /**
     * KR-08: deletes a purged workspace's captured work, the kept places of its deleted feedback copies
     * (#5584) and its Mentoring Plans (#5602). Changes {@code captured_version}, {@code captured_work}, {@code feedback_copy_location},
     * {@code mentoring_plan}, whose versions, people and people's own changes go with it.
     */
    WORKSPACE_PURGE(true),

    /**
     * KR-08: expires ready account exports past their download window and drops their payload. Changes
     * {@code account_export}.
     */
    EXPIRED_EXPORTS(false),

    /**
     * ADR 0165: deletes captured versions past their expiry date, and a captured work with its last version. Changes
     * {@code captured_version}, {@code captured_work}.
     */
    EXPIRED_CAPTURES(false),

    /**
     * KR-08: moves an unclaimed account's kept places of its deleted feedback copies (#5584), its
     * records of what Hephaestus said after a review and its names in Mentoring Plans (#5602), to the account that
     * claimed it. Reads {@code account}; changes {@code artifact_dependency},
     * {@code learning_goal}, {@code feedback_preference}, {@code own_note}, {@code feedback_copy_location}, {@code review_feedback},
     * {@code mentoring_plan_person}. It moves no {@code mentoring_plan_person_milestone}: only a person who signed in
     * changes a milestone, so an unclaimed account has none.
     */
    ACCOUNT_ABSORB(true),

    /**
     * #5090: expires an account's ready exports when an erasure, an edit, or a delete
     * changes one of their sources. The triggers on {@code feedback},
     * {@code feedback_copy}, {@code feedback_response}, {@code feedback_decision}, {@code review_check},
     * {@code captured_version}, and {@code person_data_request} call it; it takes the account's export fence shared. Changes {@code account_export}.
     */
    EXPORT_SOURCES_CHANGED(false);

    private final boolean requiresLifecycleAdmission;

    RowSweepRule(boolean requiresLifecycleAdmission) {
        this.requiresLifecycleAdmission = requiresLifecycleAdmission;
    }

    public boolean requiresLifecycleAdmission() {
        return requiresLifecycleAdmission;
    }
}
