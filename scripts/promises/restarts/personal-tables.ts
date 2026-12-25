/** The personal data map says which tables hold something of a person. These lists say what this run leaves out. */
import { readFile } from "node:fs/promises";
import path from "node:path";

const MAP = path.join(import.meta.dirname, "../../../docs/admin/dsms/personal-data-map.mdx");

/** Those of `tables` that the first column of the map names. The build fails for a table that it does not know. */
export async function personalTables(tables: readonly string[]): Promise<string[]> {
	const map = await readFile(MAP, "utf8");
	const stores = map
		.split("\n")
		.filter((line) => line.startsWith("|"))
		.map((line) => line.split("|")[1]);
	const named = new Set(
		[...stores.join("\n").matchAll(/`(?<name>[a-z_]+)`/gu)].map(({ groups }) => groups?.name),
	);
	return tables.filter((table) => named.has(table)).toSorted();
}

type Reasons = Readonly<Record<string, readonly string[]>>;

/**
 * The tables that this run can leave without a row, below the reason. `AccountErasureIntegrationTest` of the server
 * erases a person with rows in most of them. Its `nonPersonalProjections` names stores that it leaves empty. It covers
 * none of the tables of the last five reasons, so each of these names its own test.
 */
export const WITHOUT_A_ROW: Reasons = {
	"It needs an agent, and none runs on this server.": [
		"agent_action",
		"agent_run",
		"composer_transcript_part",
		"feedback_copied_identity",
		"feedback_copy_location",
		"feedback_thread_resolution",
		"growth_point",
		"llm_usage_event",
		"mentor_attempt_basis",
		"mentor_attempt_basis_edge",
		"mentor_effect",
		"mentor_event",
		"mentor_message",
		"mentor_owner",
		"mentor_place",
		"person_evidence_copy",
		"problem_lineage",
		"reply_coverage",
		"review_attempt_input",
		"review_composition_basis",
		"review_item_copied_identity",
		"review_job",
		"team_advice_revision",
		"team_context",
		"work_copy_generation",
		"work_place_handoff",
	],
	"It needs a complete sync, and the stand-in for GitLab sends single events only.": [
		"activity_event",
		"commit_contributor",
		"commit_file_change",
		"commit_identity_change",
		"git_commit",
		"issue_assignee",
		"issue_comment",
		"milestone",
		"organization_membership",
		"pull_request_requested_reviewers",
		"pull_request_review",
		"pull_request_review_comment",
		"pull_request_review_thread",
		"repository_collaborator",
		"resource_reader",
	],
	"It needs GitHub, Slack or Outline.": [
		"github_installation",
		"outline_collection",
		"outline_document",
		"slack_channel_consent_event",
		"slack_message",
		"slack_monitored_channel",
		"slack_participant_consent",
		"slack_personal_context_grant",
		"slack_thread",
	],
	"Neither of the two people, nor an admin, does in this run what writes it.": [
		"account_feature",
		"account_public_activity_hidden_by_default",
		"client_sign_in_handoff",
		"connection_audit",
		"instance_llm_settings",
		"instance_settings",
		"mcp_client_grant",
		"mentor_contact_settings",
		"oauth_state_nonce",
		"passkey_credential",
		"passkey_recovery_code",
		"product_feedback_destination",
		"project_team_placement",
		"research_disclosure",
		"research_disclosure_subject",
		"result_mark",
		"support_share",
		"team_join_block",
		"workspace_onboarding_settings",
	],
	"Only an earlier release wrote it: FeedbackDecisionErasureIntegrationTest.": [
		"card_command",
		"feedback_decision",
	],
	"The removal writes it.": ["identity_restriction", "person_data_request", "privacy_journal"],
	"The mentor removes its own posts in Slack: MentorRetractWaitIntegrationTest.": [
		"person_data_external_removal",
	],
	"A removal deletes replies in Slack: UnconfirmedConversationCopyErasureIntegrationTest.": [
		"person_data_reply_deletion",
	],
	"A report was filed in GitHub: ProductFeedbackCleanupIntegrationTest.": [
		"product_feedback_cleanup",
	],
	"A removal at a provider is not settled: ProviderResourceOperationDeletionIntegrationTest.": [
		"provider_resource_operation",
	],
	"A restore reads the work at a provider again: RestoreReconcileTest.": ["restore_target_read"],
};

/** The tables whose rows the server deletes again soon, so a row can be there or gone when the test looks. */
export const SHORT_LIVED = ["event_publication", "host_pairing"];

/** The columns of bytes in which the search finds nothing of the two people, below the reason. */
export const UNREADABLE: Reasons = {
	"It is a count, not a text.": ["auth_rate_limit_bucket.state"],
	"An agent fills it, and none runs on this server.": [
		"composer_transcript_part.answer",
		"review_attempt_input.content",
	],
	"The server empties it when it has handled the event.": ["provider_event.payload"],
	"It is the work that a team handed in, and this one names nobody.": [
		"team_snapshot.content",
		"team_snapshot.normalized",
		"team_snapshot.preview",
	],
};

/** What stays of a removed person, as `text: schema.table.column`, below the reason. */
export const KEPT: Reasons = {
	"Recovery reads it to remove the person again after a restore.": [
		"number: public.privacy_journal.refs",
	],
	"The server reads it to keep out what the provider sends about the person later.": [
		"number: public.identity_restriction.provider_user_key",
		'number: public."user".native_id',
	],
	"The note belongs to the team, and no longer says who wrote it.": [
		"note: public.team_decision.note",
	],
};
