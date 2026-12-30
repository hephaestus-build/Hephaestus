import { createElement, lazy } from "react";
import {
	GitLabGroupIcon,
	GitLabCommentIcon,
	GitLabReviewListIcon,
} from "@/components/icons/gitlab-icons";
import {
	nativeViews,
	type Glyph,
	type Artwork,
	type NativeState,
} from "@/integrations/define-integration";
import {
	issue,
	state,
	mergeRequest,
	review,
	epic,
	kinds,
	discussion,
} from "@/integrations/gitlab/components/states";
import { hasSidebar } from "@/integrations/gitlab/components/work-sidebar";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { ci, headChecks } from "@/integrations/gitlab/items/pull-request/pipeline-state";
import type { NativeProps } from "@/integrations/native";
import { adapter as integration } from "./integration";

const workKinds = new Map([
	["scm.incident", kinds.incident],
	["scm.ticket", kinds.ticket],
	["scm.requirement", kinds.requirement],
	["scm.objective", kinds.objective],
	["scm.key_result", kinds.keyResult],
	["scm.test_case", kinds.testCase],
	["scm.task", kinds.task],
]);
const workIcons = new Map<string, Glyph>([
	["connection", icon.Tanuki],
	["scm.pull_request", kinds.mergeRequest.icon],
	["scm.issue", kinds.issue.icon],
	["scm.pull_request_review", GitLabReviewListIcon],
	["scm.file", icon.DocCode],
	["scm.repository", icon.Repository],
	["scm.project", icon.Project],
	["scm.branch", icon.Branch],
	["scm.commit", icon.Commit],
	["scm.label", icon.Label],
	["scm.snippet", icon.Snippet],
	["scm.check", icon.Job],
	["scm.job", icon.Job],
	["check", icon.Job],
	["branch", icon.Branch],
	["comment", GitLabCommentIcon],
	["label", icon.Label],
	["job", icon.Job],
	["pipeline", icon.Pipeline],
	["scm.review_comment", GitLabCommentIcon],
	["scm.issue_comment", GitLabCommentIcon],
	["scm.discussion", GitLabCommentIcon],
	["scm.group", GitLabGroupIcon],
	["scm.milestone", icon.Milestone],
	["scm.environment", icon.Environment],
	["scm.iteration", icon.Iteration],
	["scm.tag", icon.Tag],
	["scm.release", icon.Release],
	["scm.package", icon.Package],
	["scm.schedule", icon.Schedule],
	["scm.folder", icon.Folder],
	["scm.pipeline", icon.Pipeline],
	["scm.epic", kinds.epic.icon],
	["scm.comment", GitLabCommentIcon],
	["team", GitLabGroupIcon],
	["scm.team", GitLabGroupIcon],
	["monitor", icon.Project],
	["scm.check_rollup", icon.Pipeline],
	["scm.pull_request.opened", mergeRequest.OPEN.icon],
	["scm.pull_request.ready", GitLabReviewListIcon],
	["scm.pull_request.synchronized", icon.Commit],
	["scm.pull_request.checks_completed", icon.Pipeline],
	["scm.pull_request.edited", icon.Pencil],
	["scm.pull_request.linked_issue_updated", icon.Related],
	["scm.pull_request.merged", mergeRequest.MERGED.icon],
	["scm.pull_request.closed", mergeRequest.CLOSED.icon],
	["scm.pull_request_review.submitted", GitLabReviewListIcon],
	["scm.issue.opened", issue.OPEN.icon],
	["scm.issue.updated", icon.Pencil],
	["scm.issue.closed", issue.CLOSED.icon],
	["account", icon.User],
	["person", icon.User],
]);

const work = new Map<string, ReadonlyMap<string, NativeState>>([
	["scm.pull_request", new Map(Object.entries(mergeRequest))],
	["scm.issue", new Map(Object.entries(issue))],
	["scm.epic", new Map(Object.entries(epic))],
	["scm.pull_request_review", new Map(Object.entries(review))],
	[
		"scm.review_decision",
		new Map([
			["APPROVED", review.APPROVED],
			["CHANGES_REQUESTED", review.CHANGES_REQUESTED],
			["REVIEW_REQUIRED", review.REQUESTED],
		]),
	],
	[
		"scm.discussion",
		new Map([
			["OPEN", discussion.open],
			["RESOLVED", discussion.resolved],
		]),
	],
]);
const runs = new Map<string, NativeState>(Object.entries(ci));
const checks = new Map<string, NativeState>(Object.entries(headChecks));

const WorkContent = lazy(async () => {
	const content = await import("./components/WorkContent");
	return { default: content.WorkContent };
});
const WorkSidebar = lazy(async () => {
	const content = await import("./components/WorkContent");
	return { default: content.WorkSidebar };
});

export const adapter = {
	workDetail({ gitlab }, level) {
		if (!gitlab) {
			return;
		}
		return {
			shownCommit: gitlab.headSha,
			discussions: gitlab.discussions,
			work: gitlab.work,
			content: (afterSummary) =>
				createElement(WorkContent, { detail: gitlab, level, afterSummary }),
			sidebar: hasSidebar(gitlab)
				? createElement(WorkSidebar, { detail: gitlab, level })
				: undefined,
		};
	},
	...integration,
	...nativeViews(async () => import("@/integrations/gitlab/components/Preview")),

	kind(kind: string, traits?: readonly { code: string }[]) {
		return kind === "scm.pull_request" && traits?.some((t) => t.code === "DRAFT") === true
			? mergeRequest.DRAFT.icon
			: (workKinds.get(kind)?.icon ?? workIcons.get(kind));
	},
	state: (kind, code) => {
		if (kind === "scm.check_rollup") {
			const check = checks.get(code);
			return check && code !== "NO_PIPELINE"
				? { ...check, label: `Pipeline ${check.label.toLowerCase()}` }
				: check;
		}
		if (
			kind === "job" ||
			kind === "pipeline" ||
			kind === "scm.pipeline" ||
			kind === "scm.job" ||
			kind === "scm.check" ||
			kind === "check"
		) {
			return runs.get(code.toLowerCase()) ?? checks.get(code.toUpperCase());
		}
		const workKind = workKinds.get(kind);
		const phase = code.toUpperCase();
		if (workKind && (phase === "OPEN" || phase === "CLOSED")) {
			return { ...issue[phase], icon: workKind.icon };
		}
		return work.get(kind)?.get(phase);
	},
} satisfies Artwork;

export function suppliedState(to: NativeProps["to"]): NativeState | undefined {
	if (!to.state) {
		return;
	}
	const known =
		to.origin.provider === adapter.provider ? adapter.state(to.kind, to.state.code) : undefined;
	return known ?? state(to.state.name, icon.QuestionO);
}
