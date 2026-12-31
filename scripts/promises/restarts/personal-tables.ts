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
		[...stores.join("\n").matchAll(/`(?<name>[a-z_.]+)`/gu)].map(({ groups }) => groups?.name),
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
	"It needs the work of an agent, and the stand-in for the model gives an agent no answer.": [
		"agent_action",
		"agent_run",
		"board_feedback",
		"board_feedback_source",
		"feedback_copied_identity",
		"feedback_copy_location",
		"feedback_thread_resolution",
		"thread_message",
		"mentor_board_owner",
		"review_item_copied_identity",
		"work_copy_generation",
	],
	"The runtime writes it for a result of a review or for a session of an item, and here it has neither.":
		[
			"feedback_plan",
			"feedback_plan_advice",
			"feedback_plan_ended_session",
			"feedback_plan_problem",
			"person_quiet",
			"send_intent",
			"send_pass",
			"session_item_read",
			"session_person",
		],
	"Only a server without the runtime writes it.": ["calibration_file"],
	"It needs a complete sync, and the stand-in for GitLab sends single events only.": [
		"commit_contributor",
		"commit_file_change",
		"commit_identity_change",
		"git_commit",
		"gitlab.approval",
		"gitlab.discussion",
		"gitlab.group_member",
		"gitlab.issue_assignee",
		"gitlab.merge_request_assignee",
		"gitlab.milestone",
		"gitlab.note",
		"gitlab.project_member",
		"gitlab.reviewer",
	],
	"It needs GitHub, Slack or Outline.": [
		"github.comment",
		"github.installation",
		"github.issue",
		"github.issue_assignee",
		"github.milestone",
		"github.organization_member",
		"github.pull_request",
		"github.pull_request_assignee",
		"github.repository_access",
		"github.repository_collaborator",
		"github.requested_reviewer",
		"github.requested_team",
		"github.review",
		"github.review_comment",
		"github.review_thread",
		"github.team_member",
		"outline.collection",
		"outline.document",
		"slack.channel_consent_event",
		"slack.channel_member",
		"slack.message",
		"slack.channel",
		"slack.participant_consent",
		"slack.personal_context_grant",
		"slack.thread",
	],
	"Neither of the two people, nor an admin, does in this run what writes it.": [
		"account_feature",
		"account_public_activity_hidden_by_default",
		"calibration_session",
		"client_sign_in_handoff",
		"connection_audit",
		"instance_llm_settings",
		"mcp_client_grant",
		"mentor_contact_settings",
		"oauth_state_nonce",
		"operator_statement",
		"passkey_credential",
		"passkey_recovery_code",
		"product_feedback_destination",
		"research_disclosure",
		"research_disclosure_subject",
		"result_mark",
		"silent_mode",
		"workflow_decision",
		"workspace_onboarding_settings",
	],
	"Only an earlier release wrote it: FeedbackDecisionErasureIntegrationTest.": [
		"card_command",
		"feedback_decision",
	],
	"The removal writes it.": ["identity_restriction", "person_data_request", "privacy_journal"],
	"A removal deletes replies in Slack: SlackAnswerErasureIntegrationTest.": [
		"person_data_reply_deletion",
	],
	"A removal at a provider is not settled: ProviderResourceOperationDeletionIntegrationTest.": [
		"provider_resource_operation",
	],
	"A restore reads the work at a provider again: RestoreReconcileTest.": ["restore_target_read"],
};

/** The server writes these rows on its own, some time after the start of a trial or a question to the Mentor. */
export const WRITTEN_LATER = ["item_news", "item_news_head", "llm_usage_event"];

/** The tables whose rows the server deletes again soon, so a row can be there or gone when the test looks. */
export const SHORT_LIVED = ["event_publication", "host_pairing"];

/** The columns of bytes in which the search finds nothing of the two people, below the reason. */
export const UNREADABLE: Reasons = {
	"It is a count, not a text.": ["auth_rate_limit_bucket.state"],
	"The server empties it when it has handled the event.": ["provider_event.payload"],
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
};
