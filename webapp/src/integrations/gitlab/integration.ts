import {
	GitLabCommentIcon,
	GitLabGroupIcon,
	GitLabReviewListIcon,
} from "@/components/icons/gitlab-icons";
import {
	nativeViews,
	type Glyph,
	type LibraryAdapter,
	type NativeState,
} from "@/integrations/define-integration";
import { Mark } from "@/integrations/gitlab/components/Mark";
import {
	issue,
	mergeRequest,
	review,
	epic,
	kinds,
	discussion,
} from "@/integrations/gitlab/components/states";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { ci, headChecks } from "@/integrations/gitlab/items/pull-request/pipeline-state";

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
	["account", icon.User],
	["person", icon.User],
]);

const work = new Map<string, ReadonlyMap<string, NativeState>>([
	["scm.pull_request", new Map(Object.entries(mergeRequest))],
	["scm.issue", new Map(Object.entries(issue))],
	["scm.epic", new Map(Object.entries(epic))],
	["scm.pull_request_review", new Map(Object.entries(review))],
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

export const adapter = {
	...nativeViews(async () => import("@/integrations/gitlab/components/Preview")),
	provider: "GITLAB",
	name: "GitLab",
	mark: Mark,
	kind: (kind: string) => workKinds.get(kind)?.icon ?? workIcons.get(kind),
	state: (kind, code) => {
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
} satisfies LibraryAdapter;
