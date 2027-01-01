import type {
	Availability,
	Piece,
	Section,
} from "@/domain/integrations/contract/define-integration";

const docs = "https://docs.gitlab.com/";
const project = `${docs}user/project/`;
const mr = `${project}merge_requests/`;
const design = "https://design.gitlab.com/";
const js = "https://gitlab.com/gitlab-org/gitlab/-/blob/master/app/assets/javascripts/";
export const sources = {
	tests: `${docs}ci/testing/unit_test_reports/`,
	mergePreview: `${js}issuable/popover/components/mr_popover.vue`,
	workPreview: `${js}issuable/popover/components/work_item_popover.vue`,
	listRow: `${js}issuable/list/components/issuable_item.vue`,
	pipelineSummary: `${js}vue_merge_request_widget/components/pipeline/mr_widget_pipeline_row.vue`,
	ciIcons: `${js}ci/common/status_icons.js`,
	testSummary: `${js}ci/pipeline_details/test_reports/test_summary.vue`,
	versions: `${mr}versions/`,
	file: `${project}repository/files/`,
	tabs: `${design}components/tabs/`,
	alert: `${design}components/alert/`,
	button: `${design}components/button/`,
	link: `${design}components/link/`,
	progress: `${design}components/progress-bar/`,
	skeleton: `${design}components/skeleton-loader/`,
	search: `${design}components/search/`,
	spinner: `${design}components/spinner/`,
	breadcrumb: `${design}components/breadcrumb/`,

	reviewerSource:
		"https://gitlab.com/gitlab-org/gitlab/-/blob/master/app/assets/javascripts/sidebar/components/reviewers/uncollapsed_reviewer_list.vue",
	confidential: `${project}issues/confidential_issues/`,
	statusBadge:
		"https://gitlab.com/gitlab-org/gitlab/-/blob/master/app/assets/javascripts/issuable/components/status_badge.vue",
	system:
		"https://gitlab.com/gitlab-org/gitlab/-/blob/master/app/services/system_notes/merge_requests_service.rb",

	logo: `${design}get-started/brand-assets/`,
	tanuki: `${design}brand-logo/logomark/`,
	type: `${design}product-foundations/type-fundamentals/`,
	badge: `${design}components/badge/`,
	avatar: `${design}components/avatar/`,
	label: `${project}labels/`,
	mr,
	merge: `${mr}widgets/`,
	draft: `${mr}drafts/`,
	review: `${mr}reviews/`,
	approvals: `${mr}approvals/`,
	rules: `${mr}approvals/rules/`,
	reset: `${mr}approvals/settings/`,
	auto: `${mr}auto_merge/`,
	conflicts: `${mr}conflicts/`,
	train: `${docs}ci/pipelines/merge_trains/`,
	project,
	group: `${docs}user/group/`,
	branch: `${project}repository/branches/`,
	commit: `${project}repository/commits/`,
	issue: `${project}issues/managing_issues/`,
	health: `${project}issues/managing_issues/#health-status`,
	board: `${project}issue_board/`,
	linked: `${docs}user/work_items/linked_items/`,
	dependencies: `${mr}dependencies/`,
	work: `${docs}user/work_items/`,
	workflow: `${docs}user/work_items/status/`,
	children: `${docs}user/work_items/child_items/`,
	epic: `${docs}user/group/epics/`,
	requirement: `${project}requirements/`,
	service: `${project}service_desk/`,
	iteration: `${docs}user/group/iterations/`,
	milestone: `${project}milestones/`,
	todo: `${docs}user/todos/`,
	role: `${docs}user/permissions/`,
	access: `${project}settings/project_access_tokens/`,
	markdown: `${docs}user/markdown/#gitlab-specific-references`,
	quick: `${project}quick_actions/`,
	note: `${project}system_notes/`,
	discussion: `${docs}user/discussions/`,
	changes: `${mr}changes/`,
	suggestion: `${mr}reviews/suggestions/`,
	pipeline: `${docs}ci/pipelines/`,
	job: `${docs}ci/jobs/`,
	manual: `${docs}ci/jobs/job_control/`,
	log: `${docs}ci/jobs/job_logs/`,
	coverage: `${docs}ci/testing/code_coverage/`,
	environment: `${docs}ci/environments/`,
	deployment: `${docs}ci/environments/deployments/`,
	tag: `${project}repository/tags/`,
	release: `${project}releases/`,
	snippet: `${docs}user/snippets/`,
	check: `${docs}api/merge_requests/`,
};
export const example = { status: "example" } satisfies Availability;
export function available(field: string): Availability {
	return { status: "available", field };
}
export function needed(field: string): Availability {
	return { status: "needed", field };
}
export const jobFacts = needed("Job name, stage and detailed status");
export const stageFacts = needed("Pipeline ID, ref, commit, stage results and jobs");
export const ruleFacts = needed("Approval rules, eligible approvers and approvals per rule");
export const threadFacts = needed("Thread, ordered notes, diff position and resolution");
export const planFacts = needed("Work item type, parent, status and planning fields");
export const discussionFacts = needed("Discussion ID and observed resolution");
export const reviewFacts = available("WorkItem.reviewers[].state");
export const changeFacts = available("WorkItem.type, state and isDraft");
export const issueFacts = available("WorkItem.type and state");
export const mergeFacts = needed("Merge checks and their results");
export const activityFacts = needed("System note with actor, target and time");

export type Id = `GL-${number}`;
export function piece(
	section: Section,
	id: Id,
	label: string,
	source: string,
	availability: Availability,
	render: Piece["render"],
	options: Pick<Piece, "note" | "wide" | "compare"> = {},
): Piece {
	return { section, id, label, source, availability, render, ...options };
}
