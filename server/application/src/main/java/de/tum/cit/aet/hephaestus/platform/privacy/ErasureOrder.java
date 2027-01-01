package de.tum.cit.aet.hephaestus.platform.privacy;

import static de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner.ACCOUNTS;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner.AI;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner.CONNECTIONS;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner.DELIVERY;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner.MENTORING;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner.PRACTICES;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner.REVIEWS;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner.WORK;
import static de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner.WORKSPACES;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner;
import java.util.List;

/**
 * The order of a person's erasure. Each step commits before the next one starts, so a later step cannot find rows by
 * what an earlier one erased, and a request can stop between any two of them.
 *
 * <p>A comment gives the reason for a place. Where there is none, the reason is unknown: do not move such a step without
 * a check of what it reads. The server does not start if this list and the stores of the modules differ.
 */
final class ErasureOrder {
    private ErasureOrder() {}

    record Step(Owner owner, String store) {}

    /**
     * The modules that keep more for an account than their stores, in the order in which the account step asks them. All
     * of them join its one transaction, after the actions of the account. The reason for this order is unknown.
     */
    static final List<Owner> REFERENCES =
            List.of(ACCOUNTS, AI, CONNECTIONS, DELIVERY, MENTORING, Owner.INSTANCE, WORKSPACES);

    static final List<Step> STEPS = List.of(
            // Count files before the deletion of a capture cascades to them.
            new Step(REVIEWS, "workflow_conversation"),
            // Remove captures while the reviews still identify the copies of the person.
            new Step(REVIEWS, "evaluation_case"),
            // Delete personal targets before Work retires a capture and its shared traces.
            new Step(REVIEWS, "review_target"),
            new Step(WORK, "artifact"),
            new Step(ACCOUNTS, "event_publication"),
            // Before the reviews and the results: a review that still runs finds its version gone and writes no result.
            new Step(WORK, "captured_version"),
            new Step(MENTORING, "feedback_response"),
            // Clear the actor before the thread messages that name the actor are removed.
            // Before feedback_copy, whose rows name the replies.
            new Step(MENTORING, "slack_reply_deletion"),
            new Step(MENTORING, "work_copy_generation"),
            new Step(MENTORING, "feedback_copy"),
            new Step(MENTORING, "feedback_basis"),
            new Step(MENTORING, "trial"),
            // After feedback_copy: the step then finds the writes that still hold a lane by the feedback itself.
            new Step(MENTORING, "feedback"),
            new Step(MENTORING, "feedback_decision_actor"),
            new Step(MENTORING, "check_mark_created_actor"),
            new Step(MENTORING, "check_mark_removed_actor"),
            new Step(REVIEWS, "evidence_author"),
            // The first two find an identity by its key, so they go before the step that empties the identity.
            new Step(REVIEWS, "evidence_person"),
            new Step(REVIEWS, "check_person"),
            new Step(REVIEWS, "dispute_created_actor"),
            new Step(REVIEWS, "dispute_decided_actor"),
            new Step(REVIEWS, "evaluator_output_actor"),
            new Step(MENTORING, "review"),
            new Step(MENTORING, "review_batch"),
            new Step(MENTORING, "review_schedule"),
            // After feedback: a withdrawal hides the text of its feedback until that is gone.
            new Step(MENTORING, "feedback_decision"),
            // After feedback, whose writers lock it before this record.
            new Step(MENTORING, "review_feedback"),
            new Step(MENTORING, "review_item"),
            // Keep the people of a review until the trial report and review items that identify them are erased.
            new Step(REVIEWS, "review_person"),
            // After review_item, whose rows tell whose words a result copied.
            new Step(MENTORING, "review_check"),
            // After result, whose step deletes the sightings: a problem goes when it has no sighting any more.
            new Step(MENTORING, "problem"),
            // After result: a result must not stand without its mark.
            new Step(MENTORING, "check_mark"),
            // After every step that deletes the person's feedback.
            new Step(MENTORING, "feedback_copy_location"),
            new Step(WORKSPACES, "host_pairing"),
            new Step(Owner.INSTANCE, "research_disclosure"),
            new Step(Owner.INSTANCE, "research_disclosure_subject"),
            new Step(AI, "llm_usage_event"),
            new Step(WORK, "activity_automation"),
            new Step(MENTORING, "slack_message"),
            new Step(MENTORING, "slack_thread"),
            new Step(MENTORING, "personal_message_delivery"),
            new Step(MENTORING, "personal_message_place"),
            new Step(MENTORING, "slack_direct_message_grant"),
            new Step(MENTORING, "slack_channel_consent_event"),
            new Step(MENTORING, "slack_participant_consent"),
            new Step(MENTORING, "slack_channel_member"),
            new Step(MENTORING, "slack_team_member"),
            new Step(ACCOUNTS, "identity_restriction"),
            // Revoking a grant also deletes the access records for its files.
            new Step(WORK, "figma.file_access"),
            new Step(WORK, "figma.member_grant"),
            new Step(WORK, "figma_file_author"),
            new Step(WORK, "outline.document_user"),
            new Step(WORK, "outline.group_membership"),
            new Step(WORK, "outline.collection_membership"),
            new Step(REVIEWS, "review_occasion"),
            new Step(MENTORING, "slack_monitored_channel"),
            new Step(WORKSPACES, "workspace_onboarding_settings"),
            new Step(WORK, "github.issue_assignee"),
            new Step(WORK, "github.pull_request_assignee"),
            new Step(WORK, "gitlab.issue_assignee"),
            new Step(WORK, "gitlab.merge_request_assignee"),
            new Step(CONNECTIONS, "oauth_state_nonce"),
            new Step(WORK, "github.organization_member"),
            new Step(WORK, "gitlab.group_member"),
            new Step(WORK, "gitlab.project_member"),
            new Step(WORK, "github.requested_reviewer"),
            new Step(WORK, "gitlab.reviewer"),
            new Step(WORK, "gitlab.approval"),
            new Step(WORK, "github.repository_collaborator"),
            new Step(WORK, "github.repository_access"),
            new Step(WORK, "gitlab.project_access"),
            new Step(WORK, "github.team_member"),
            new Step(WORK, "git_commit_authored_content"),
            new Step(WORK, "commit_file_change"),
            new Step(WORK, "git_repository_history"),
            new Step(WORK, "commit_identity_change"),
            new Step(CONNECTIONS, "installation_account"),
            new Step(WORK, "commit_contributor"),
            new Step(WORK, "github.comment"),
            new Step(WORK, "github.review"),
            new Step(WORK, "github.review_comment"),
            new Step(WORK, "github.review_thread"),
            new Step(WORK, "gitlab.note"),
            new Step(WORK, "gitlab.discussion"),
            new Step(WORK, "git_commit"),
            new Step(WORK, "git_commit_committer"),
            new Step(WORK, "github.issue"),
            // Before github.pull_request, which names the author of the checks.
            new Step(WORK, "github.status_check_rollup_context"),
            new Step(WORK, "github.pull_request"),
            new Step(WORK, "github.pull_request_merger"),
            new Step(WORK, "github.issue_closer"),
            new Step(WORK, "github.pull_request_closer"),
            new Step(WORK, "gitlab.issue"),
            // Before gitlab.merge_request, which names the author of the jobs and the suites.
            new Step(WORK, "gitlab.pipeline_job"),
            new Step(WORK, "gitlab.pipeline_test_suite"),
            new Step(WORK, "gitlab.merge_request"),
            new Step(WORK, "gitlab.merge_request_merger"),
            new Step(WORK, "gitlab.merge_request_closer"),
            new Step(WORK, "gitlab.issue_closer"),
            new Step(WORK, "github.reviewer_requester"),
            new Step(WORK, "gitlab.reviewer_requester"),
            new Step(WORK, "github.team_requester"),
            new Step(WORK, "github.milestone"),
            new Step(WORK, "gitlab.milestone"),
            new Step(WORK, "outline_document_collaborator"),
            new Step(WORK, "outline_document_editor"),
            new Step(WORK, "outline_comment_resolver"),
            new Step(WORK, "outline_comment"),
            new Step(WORK, "outline_revision"),
            new Step(WORK, "outline_document"),
            new Step(MENTORING, "mentoring_plan_person"),
            new Step(MENTORING, "mentoring_plan_person_milestone"),
            new Step(MENTORING, "feedback_plan"),
            new Step(MENTORING, "send_intent"),
            new Step(MENTORING, "item_news"),
            new Step(MENTORING, "person_quiet"),
            new Step(MENTORING, "agreed_moment"),
            new Step(MENTORING, "send_pass"),
            new Step(MENTORING, "session_item_read"),
            new Step(MENTORING, "feedback_plan_ended_session"),
            new Step(MENTORING, "session_person"),
            // This place decides no lock order, because each step is a transaction of its own.
            new Step(DELIVERY, "agent_action"),
            new Step(Owner.INSTANCE, "product_feedback_filing"),
            new Step(CONNECTIONS, "connection_audit"),
            new Step(AI, "instance_llm_settings"),
            new Step(WORK, "item_event"),
            new Step(WORK, "item_event_on_behalf_of"),
            new Step(WORK, "item_event_change"),
            new Step(WORK, "item_event_evidence"),
            new Step(WORK, "item_event_requester"),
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
            new Step(PRACTICES, "learning_entry_version"),
            new Step(WORKSPACES, "membership"),
            new Step(WORK, "provider_user"),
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
            // The step waits until each tool has answered about its comments. So what needs no tool goes first.
            new Step(MENTORING, "resting_comment"),
            // After every step whose rows these copies find.
            // After every store whose rows can be in the personal space, and before the account.
            new Step(WORKSPACES, "workspace"),
            // The account stays as a tombstone. The step also clears what each module keeps for it.
            new Step(ACCOUNTS, "account"),
            // After every step whose rows these copies find.
            new Step(MENTORING, "review_item_copied_identity"),
            new Step(ACCOUNTS, "person_data_request"),
            // After the steps that erase what these events would write.
            new Step(CONNECTIONS, "provider_event"),
            new Step(CONNECTIONS, "provider_event_replay"),
            // After every step that erases a source: a session can look at one until then.
            new Step(WORK, "session_look"));
}
