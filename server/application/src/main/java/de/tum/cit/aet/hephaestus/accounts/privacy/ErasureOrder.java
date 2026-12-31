package de.tum.cit.aet.hephaestus.accounts.privacy;

import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner.ACCOUNTS;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner.AI;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner.CONNECTIONS;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner.DELIVERY;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner.MENTOR;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner.PRACTICES;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner.REVIEWS;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner.WORK;
import static de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner.WORKSPACES;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner;
import java.util.List;

/**
 * The order of a person's erasure. Each step commits before the next one starts, so a later step cannot find rows by
 * what an earlier one erased, and a request can stop between any two of them.
 *
 * <p>A comment gives the reason for a place. Where there is none, the reason is unknown: do not move such a step without
 * a check of what it reads. The server does not start if this list and the stores of the modules differ.
 */
final class ErasureOrder {
    /** The last step. It redacts what other people's conversations read of rows that every other step erases. */
    static final String COPIES = "conversation_entry_tool_result_copy";

    private ErasureOrder() {}

    record Step(Owner owner, String store) {}

    /**
     * The modules that keep more for an account than their stores, in the order in which the account step asks them. All
     * of them join its one transaction, after the actions of the account. The reason for this order is unknown.
     */
    static final List<Owner> REFERENCES =
            List.of(ACCOUNTS, AI, CONNECTIONS, DELIVERY, MENTOR, Owner.INSTANCE, WORKSPACES);

    static final List<Step> STEPS = List.of(
            // Count files before the deletion of a capture cascades to them.
            new Step(REVIEWS, "calibration_file"),
            new Step(REVIEWS, "calibration_session"),
            // Remove captures while the reviews still identify the copies of the person.
            new Step(REVIEWS, "calibration_capture"),
            new Step(REVIEWS, "person_evidence_copy"),
            // After person_evidence_copy, whose step cancels the jobs and deletes the inputs of most attempts.
            new Step(REVIEWS, "review_attempt_input"),
            // After cancellation of the jobs, while the evidence receipts still identify their steps.
            new Step(REVIEWS, "review_step"),
            // Delete personal targets before Work retires a capture and its shared traces.
            new Step(REVIEWS, "review_target"),
            new Step(WORK, "artifact"),
            new Step(ACCOUNTS, "event_publication"),
            new Step(MENTOR, "conversation_entry_feedback_copy"),
            // Before the reviews and the results: a review that still runs finds its version gone and writes no result.
            new Step(WORK, "captured_version"),
            new Step(MENTOR, "feedback_response"),
            // Clear the actor before the thread messages that name the actor are removed.
            new Step(DELIVERY, "feedback_thread_resolution_actor"),
            new Step(MENTOR, "feedback_thread_resolution"),
            // Before feedback_copy and conversation_entry, whose rows name the replies.
            new Step(MENTOR, "slack_reply_deletion"),
            new Step(MENTOR, "work_copy_generation"),
            new Step(MENTOR, "feedback_copy"),
            new Step(MENTOR, "feedback_basis"),
            new Step(MENTOR, "trial"),
            // After feedback_copy: the step then finds the writes that still hold a lane by the feedback itself.
            new Step(MENTOR, "feedback"),
            new Step(MENTOR, "feedback_decision_actor"),
            new Step(MENTOR, "result_mark_created_actor"),
            new Step(MENTOR, "result_mark_removed_actor"),
            new Step(REVIEWS, "evidence_author"),
            new Step(MENTOR, "review"),
            new Step(MENTOR, "review_batch"),
            new Step(MENTOR, "review_schedule"),
            // After feedback, which must have deleted every command. This step fails if one is left.
            new Step(MENTOR, "card_command"),
            // After feedback: a withdrawal hides the text of its feedback until that is gone.
            new Step(MENTOR, "feedback_decision"),
            // After feedback, whose writers lock it before this record.
            new Step(MENTOR, "review_feedback"),
            new Step(MENTOR, "review_item"),
            // Keep the people of a review until the trial report and review items that identify them are erased.
            new Step(REVIEWS, "review_person"),
            // After review_item, whose rows tell whose words a result copied.
            new Step(MENTOR, "result"),
            // After result, whose step deletes the sightings: a problem goes when it has no sighting any more.
            new Step(MENTOR, "problem"),
            // After result: a result must not stand without its mark.
            new Step(MENTOR, "result_mark"),
            new Step(MENTOR, "migrated_result_text"),
            // After every step that deletes the person's feedback.
            new Step(MENTOR, "feedback_copy_location"),
            new Step(WORKSPACES, "host_pairing"),
            new Step(Owner.INSTANCE, "research_disclosure"),
            new Step(Owner.INSTANCE, "research_disclosure_subject"),
            new Step(MENTOR, "conversation_entry"),
            new Step(MENTOR, "conversation_turn"),
            new Step(MENTOR, "conversation"),
            new Step(AI, "llm_usage_event"),
            new Step(AI, "review_job"),
            new Step(WORK, "activity_automation"),
            new Step(MENTOR, "slack_message"),
            new Step(WORK, "activity_event"),
            new Step(MENTOR, "slack_thread"),
            new Step(MENTOR, "slack_personal_context_grant"),
            new Step(MENTOR, "slack_channel_consent_event"),
            new Step(MENTOR, "slack_participant_consent"),
            new Step(MENTOR, "slack_channel_member"),
            new Step(ACCOUNTS, "identity_restriction"),
            new Step(WORK, "organization"),
            new Step(WORK, "outline_collection"),
            new Step(WORK, "repository"),
            new Step(REVIEWS, "review_occasion"),
            new Step(MENTOR, "slack_monitored_channel"),
            new Step(WORK, "team"),
            new Step(WORK, "team_repository_permission"),
            new Step(WORKSPACES, "workspace_onboarding_settings"),
            new Step(WORK, "issue_assignee"),
            new Step(WORK, "github.issue_assignee"),
            new Step(WORK, "github.pull_request_assignee"),
            new Step(WORK, "gitlab.issue_assignee"),
            new Step(WORK, "gitlab.merge_request_assignee"),
            new Step(CONNECTIONS, "oauth_state_nonce"),
            new Step(WORK, "organization_membership"),
            new Step(WORK, "github.organization_member"),
            new Step(WORK, "gitlab.group_member"),
            new Step(WORK, "gitlab.project_member"),
            new Step(WORK, "pull_request_requested_reviewers"),
            new Step(WORK, "github.requested_reviewer"),
            new Step(WORK, "gitlab.reviewer"),
            new Step(WORK, "gitlab.approval"),
            new Step(WORK, "repository_collaborator"),
            new Step(WORK, "github.repository_collaborator"),
            new Step(WORK, "resource_reader"),
            new Step(WORK, "github.repository_access"),
            new Step(WORK, "gitlab.project_access"),
            new Step(WORK, "team_inherited_member"),
            new Step(WORK, "team_membership"),
            new Step(WORK, "github.team_member"),
            new Step(WORK, "git_commit_authored_content"),
            new Step(WORK, "commit_file_change"),
            new Step(WORK, "git_repository_history"),
            new Step(WORK, "commit_identity_change"),
            new Step(CONNECTIONS, "installation_account"),
            new Step(CONNECTIONS, "github_installation"),
            new Step(CONNECTIONS, "github_installation_adopted"),
            new Step(WORK, "commit_contributor"),
            new Step(WORK, "issue_comment"),
            new Step(WORK, "github.comment"),
            new Step(WORK, "pull_request_review"),
            new Step(WORK, "github.review"),
            new Step(WORK, "pull_request_review_comment"),
            new Step(WORK, "github.review_comment"),
            new Step(WORK, "pull_request_review_thread"),
            new Step(WORK, "github.review_thread"),
            new Step(WORK, "gitlab.note"),
            new Step(WORK, "gitlab.discussion"),
            new Step(WORK, "git_commit"),
            new Step(WORK, "git_commit_committer"),
            new Step(WORK, "issue"),
            new Step(WORK, "github.issue"),
            new Step(WORK, "github.pull_request"),
            new Step(WORK, "issue_merger"),
            new Step(WORK, "github.pull_request_merger"),
            new Step(WORK, "issue_closer"),
            new Step(WORK, "github.issue_closer"),
            new Step(WORK, "github.pull_request_closer"),
            new Step(WORK, "gitlab.issue"),
            new Step(WORK, "gitlab.merge_request"),
            new Step(WORK, "gitlab.merge_request_merger"),
            new Step(WORK, "gitlab.merge_request_closer"),
            new Step(WORK, "gitlab.issue_closer"),
            new Step(WORK, "requested_reviewer_requester"),
            new Step(WORK, "github.reviewer_requester"),
            new Step(WORK, "gitlab.reviewer_requester"),
            new Step(WORK, "requested_team_requester"),
            new Step(WORK, "github.team_requester"),
            new Step(WORK, "milestone"),
            new Step(WORK, "github.milestone"),
            new Step(WORK, "gitlab.milestone"),
            new Step(WORK, "outline_document_collaborator"),
            new Step(WORK, "outline_document_editor"),
            new Step(WORK, "outline_comment_resolver"),
            new Step(WORK, "outline_comment"),
            new Step(WORK, "outline_revision"),
            new Step(WORK, "outline_document"),
            new Step(MENTOR, "mentor_check_in"),
            new Step(MENTOR, "mentor_contact_settings"),
            new Step(MENTOR, "mentoring_plan_person"),
            new Step(MENTOR, "mentoring_plan_person_milestone"),
            new Step(MENTOR, "feedback_plan"),
            new Step(MENTOR, "send_intent"),
            new Step(MENTOR, "item_news"),
            new Step(MENTOR, "feedback_plan_advice"),
            new Step(MENTOR, "person_quiet"),
            new Step(MENTOR, "send_pass"),
            new Step(MENTOR, "session_item_read"),
            new Step(MENTOR, "feedback_plan_ended_session"),
            new Step(MENTOR, "session_person"),
            // This place decides no lock order, because each step is a transaction of its own.
            new Step(DELIVERY, "agent_action"),
            new Step(AI, "agent_run"),
            new Step(Owner.INSTANCE, "product_feedback_filing"),
            new Step(CONNECTIONS, "connection_audit"),
            new Step(CONNECTIONS, "github_installation_decider"),
            new Step(AI, "instance_llm_settings"),
            new Step(WORK, "item_event"),
            new Step(WORK, "item_event_evidence"),
            new Step(WORK, "item_event_requester"),
            new Step(WORK, "item_person"),
            new Step(DELIVERY, "notification_subscription"),
            new Step(PRACTICES, "practice_version"),
            new Step(Owner.INSTANCE, "product_feedback"),
            new Step(Owner.INSTANCE, "product_feedback_consent"),
            new Step(Owner.INSTANCE, "product_feedback_destination"),
            new Step(Owner.INSTANCE, "product_feedback_resolver"),
            new Step(WORK, "sync_job"),
            // A publication changes its version before it writes its own row. Keep that lock order.
            new Step(PRACTICES, "practice_version_publication"),
            new Step(PRACTICES, "workflow_decision"),
            new Step(WORKSPACES, "membership"),
            new Step(WORK, "user"),
            new Step(ACCOUNTS, "privacy_journal"),
            new Step(DELIVERY, "silent_mode"),
            new Step(ACCOUNTS, "auth_event"),
            new Step(ACCOUNTS, "config_audit_event"),
            new Step(ACCOUNTS, "config_audit_event_acting_account"),
            new Step(ACCOUNTS, "config_audit_event_membership_subject"),
            new Step(ACCOUNTS, "account_export"),
            new Step(ACCOUNTS, "account_feature"),
            new Step(ACCOUNTS, "account_public_activity_hidden_by_default"),
            new Step(ACCOUNTS, "auth_rate_limit_bucket"),
            new Step(ACCOUNTS, "consent_decision"),
            new Step(ACCOUNTS, "identity"),
            new Step(ACCOUNTS, "issued_jwt"),
            new Step(ACCOUNTS, "client_session"),
            new Step(ACCOUNTS, "client_sign_in_handoff"),
            new Step(ACCOUNTS, "mcp_client_grant"),
            new Step(ACCOUNTS, "passkey_challenge"),
            new Step(ACCOUNTS, "passkey_credential"),
            new Step(ACCOUNTS, "passkey_recovery_code"),
            new Step(ACCOUNTS, "person_data_request_administration"),
            new Step(ACCOUNTS, "person_data_store_administration"),
            // After every step whose rows these copies find.
            new Step(MENTOR, "feedback_copied_identity"),
            // After every store whose rows can be in the personal space, and before the account.
            new Step(WORKSPACES, "workspace"),
            // The account stays as a tombstone. The step also clears what each module keeps for it.
            new Step(ACCOUNTS, "account"),
            // After every step whose rows these copies find.
            new Step(MENTOR, "review_item_copied_identity"),
            new Step(ACCOUNTS, "person_data_request"),
            // After the steps that erase what these events would write, and before the last step.
            new Step(CONNECTIONS, "provider_event"),
            new Step(CONNECTIONS, "provider_event_replay"),
            // Always last, for the reason that its name gives.
            new Step(MENTOR, COPIES));
}
