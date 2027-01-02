import { cn } from "cn";
import type { Board, Piece, Availability } from "@/domain/integrations/contract/define-integration";
import { GitLabActivity, GitLabTimeline, actions } from "@/integrations/gitlab/components/Activity";
import { Badge } from "@/integrations/gitlab/components/Badge";
import { GitLabDiff } from "@/integrations/gitlab/components/Diff";
import { GitLabAvatar, GitLabIdentity } from "@/integrations/gitlab/components/Identity";
import { Label as IssueLabel, type LabelInfo } from "@/integrations/gitlab/components/Label";
import { Mark } from "@/integrations/gitlab/components/Mark";
import { GitLabNote } from "@/integrations/gitlab/components/Note";
import { GitLabPreview } from "@/integrations/gitlab/components/Preview";
import {
	GitLabKind,
	GitLabReference,
	type Reference,
} from "@/integrations/gitlab/components/Reference";
import { kinds, state } from "@/integrations/gitlab/components/states";
import { Brand } from "@/integrations/gitlab/foundations/Brand";
import * as x from "@/integrations/gitlab/foundations/fixtures";
import { GitLabCodeIcon, GitLabCommentsIcon } from "@/integrations/gitlab/foundations/gitlab-icons";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { adapter } from "@/integrations/gitlab/integration";
import { GitLabReviewers } from "@/integrations/gitlab/items/pull-request/GitLabReviewers";
import {
	GitLabJob,
	GitLabPipeline,
	GitLabJobTrace,
	GitLabStages,
	GitLabCoverage,
} from "@/integrations/gitlab/items/pull-request/Pipeline";
import {
	GitLabRules,
	GitLabMergeBox,
	GitLabThread,
	GitLabSuggestion,
	GitLabPendingReview,
} from "@/integrations/gitlab/items/pull-request/Review";
import {
	GitLabIssueCard,
	GitLabHeader,
	GitLabMergeRequest,
	GitLabRow,
	GitLabPlan,
	GitLabTodo,
	GitLabMilestone,
} from "@/integrations/gitlab/items/pull-request/Work";
import {
	GitLabProject,
	GitLabCommit,
	GitLabEnvironment,
} from "@/integrations/gitlab/items/repository/Project";
import {
	available,
	activityFacts,
	example,
	jobFacts,
	mergeFacts,
	needed,
	piece,
	planFacts,
	ruleFacts,
	sources as s,
	stageFacts,
	threadFacts,
	type Id,
} from "./catalog";
import { details } from "./details";
import { lifecycle, flows } from "./lifecycle";
import tone from "@/integrations/gitlab/components/State.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

const wide = { wide: true };
const namedWork = available("WorkItem.type, number and title");
const person = available("UserInfo.name and login");
const project = available("ActivityRepository.name");
const plan = needed("Work item type, IID and title");
const note = needed("Authorized note body, author and creation time");
const suggestion = needed("Suggestion text, position and application status");
const labelFacts = available("RepositoryInfo.labels[].name and color");
const commitFacts = needed("Commit title, author, SHA and pipeline result");
const first = { kind: "mergeRequest", iid: x.change.iid } satisfies Reference;
const issue = { kind: "issue", iid: x.issue.iid } satisfies Reference;
const epic = { kind: "epic", iid: x.goal.iid } satisfies Reference;
const patch = { kind: "commit", sha: x.sha } satisfies Reference;

const brand = [
	piece("brand", "GL-01", "GitLab logo", s.logo, example, (r) => <Brand register={r} />),
	piece("brand", "GL-02", "Tanuki", s.tanuki, example, (r) => (
		<div className={cn(css.base, css.row)}>
			{[12, 16, 24, r === "compact" ? 32 : 48].map((size) => (
				<Mark key={size} size={size} aria-hidden={false} />
			))}
		</div>
	)),
	piece("brand", "GL-03", "GitLab Sans", s.type, example, (r) => (
		<div className={cn(css.base, css.stack)}>
			<b className={r === "native" ? css.title : undefined}>Merge requests</b>
			<span>Open 14 · Merged 82 · Closed 5</span>
		</div>
	)),
	piece("brand", "GL-04", "GitLab Mono", s.type, example, (r) => (
		<div className={cn(css.base, css.row)}>
			<GitLabReference value={{ kind: "branch", name: x.branch }} register={r} />
			<GitLabReference value={patch} register={r} />
		</div>
	)),
	piece("brand", "GL-05", "Badge variants", s.badge, example, (r) => (
		<div className={cn(css.base, css.row)}>
			{[
				state("Protected", icon.Lock),
				state("Confidential", icon.EyeSlash, tone.warning),
				state("Verified", icon.StatusSuccess, tone.success),
			].map((def) => (
				<Badge key={def.label} value={def} register={r} />
			))}
		</div>
	)),
] satisfies Piece[];

function kind(
	id: Id,
	item: { kind: keyof typeof kinds; iid: number; title: string },
	source: string,
	availability: Availability = plan,
) {
	return piece("kinds", id, kinds[item.kind].label, source, availability, (r) => (
		<GitLabKind item={item} register={r} />
	));
}
function labelPiece(id: Id, value: LabelInfo) {
	return piece(
		"kinds",
		id,
		value.name.includes("::") ? "Scoped label" : "Label",
		s.label,
		labelFacts,
		(r) => <IssueLabel register={r} label={value} />,
	);
}
const work = [
	kind("GL-10", x.change, s.mr, namedWork),
	kind("GL-11", x.goal, s.epic),
	kind("GL-12", x.issue, s.issue, namedWork),
	kind("GL-13", x.parser, s.work),
	kind("GL-14", { kind: "incident", iid: 71, title: "Catalog searches time out" }, s.work),
	kind("GL-15", { kind: "ticket", iid: 74, title: "Search drops a quoted author name" }, s.service),
	kind(
		"GL-16",
		{ kind: "objective", iid: 8, title: "Make catalog records easier to find" },
		s.work,
	),
	kind("GL-17", { kind: "keyResult", iid: 9, title: "Cut empty results by 10%" }, s.work),
	kind("GL-18", { kind: "testCase", iid: 91, title: "Search with spaces before a quote" }, s.work),
	kind(
		"GL-19",
		{ kind: "requirement", iid: 92, title: "Keep matching words in order" },
		s.requirement,
	),
	piece("kinds", "GL-20", "Project", s.project, project, (r) => (
		<GitLabProject path={x.path} register={r} />
	)),
	piece("kinds", "GL-21", "Group", s.group, needed("Group path and display name"), (r) => (
		<GitLabIdentity actor={x.group} register={r} />
	)),
	piece(
		"kinds",
		"GL-22",
		"Commit",
		s.commit,
		commitFacts,
		(r) => (
			<GitLabCommit
				sha={x.sha}
				title="Trim whitespace before tokenizing"
				by={x.nia}
				age="1 hour ago"
				result="success"
				register={r}
			/>
		),
		wide,
	),
	piece("kinds", "GL-23", "Branch", s.branch, needed("Source branch name"), (r) => (
		<GitLabReference value={{ kind: "branch", name: x.branch }} register={r} />
	)),
	piece("kinds", "GL-24", "File", s.changes, available("ItemRef.kind and path"), (r) => (
		<span className={cn(css.base, css.row)}>
			<GitLabCodeIcon size={r === "native" ? glSize.icon : glSize.inline} />
			<bdi className={css.code}>{x.diff.location}</bdi>
		</span>
	)),
	piece(
		"kinds",
		"GL-25",
		"Milestone",
		s.milestone,
		needed("Milestone dates and closed item count"),
		(r) => (
			<GitLabMilestone title={x.milestone} dates="1–31 Mar" closed={17} total={25} register={r} />
		),
	),
	piece(
		"kinds",
		"GL-26",
		"Iteration",
		s.iteration,
		needed("Iteration title, dates and cadence"),
		(r) => (
			<div className={cn(css.base, css.row)}>
				<icon.Iteration size={r === "native" ? glSize.icon : glSize.inline} />
				<b>{x.iteration}</b>
				<span className={css.subtle}>15–21 Mar</span>
			</div>
		),
	),
	labelPiece("GL-27", x.priority),
	labelPiece("GL-28", x.reviewing),
	labelPiece("GL-29", x.bug),
	labelPiece("GL-30", x.waiting),
	labelPiece("GL-31", x.help),
	piece("kinds", "GL-32", "Job", s.job, jobFacts, (r) => (
		<GitLabJob register={r} job={x.failedJob} />
	)),
	piece("kinds", "GL-33", "Pipeline mini graph", s.pipeline, stageFacts, (r) => (
		<GitLabStages stages={x.running.stages} register={r} />
	)),
	piece(
		"kinds",
		"GL-34",
		"Review app",
		s.environment,
		needed("Environment, deployment and commit"),
		(r) => (
			<GitLabEnvironment
				name={`review/${x.branch}`}
				phase="available"
				sha={x.sha}
				age="1 hour ago"
				register={r}
			/>
		),
	),
	piece(
		"kinds",
		"GL-35",
		"To-do item",
		s.todo,
		needed("To-do item, author and target"),
		(r) => <GitLabTodo item={x.change} actor={x.nia} phase="pending" register={r} />,
		wide,
	),
	piece("kinds", "GL-36", "Tag", s.tag, needed("Tag name and commit"), (r) => (
		<span className={cn(css.base, css.row)}>
			<icon.Tag />
			<bdi className={css.code}>v2.6.1</bdi>
			<GitLabReference value={patch} register={r} />
		</span>
	)),
	piece(
		"kinds",
		"GL-37",
		"Release",
		s.release,
		needed("Release name, tag and description"),
		(r) => (
			<div className={cn(css.base, css.stack)}>
				<div className={css.row}>
					<icon.RocketLaunch size={r === "native" ? glSize.heading : glSize.icon} />
					<b>Catalog 2.6.1</b>
					<span className={css.tag}>Latest</span>
				</div>
				<div className={css.row}>
					<icon.Tag />
					v2.6.1
				</div>
				<span>Search now keeps quoted phrases together.</span>
			</div>
		),
	),
	piece(
		"kinds",
		"GL-38",
		"Merge request review",
		s.review,
		available("WorkItem.reviewers[].user and state"),
		(r) => <GitLabReviewers reviewers={x.reviewers} register={r} />,
	),
	piece("kinds", "GL-39", "Thread", s.discussion, threadFacts, (r) => (
		<div className={cn(css.base, css.row)}>
			<GitLabCommentsIcon size={r === "native" ? glSize.icon : glSize.inline} />1 open thread{" "}
			<span className={css.tag}>+41</span>
		</div>
	)),
] satisfies Piece[];

function activity(id: Id, key: keyof typeof x.events, source = s.note) {
	const event = x.events[key];
	return piece("activities", id, actions[event.action].label, source, activityFacts, (r) => (
		<GitLabActivity event={event} register={r} />
	));
}
const activities = [
	activity("GL-100", "opened", s.mr),
	activity("GL-101", "draft", s.system),
	activity("GL-102", "ready", s.draft),
	activity("GL-103", "requested", s.review),
	activity("GL-104", "comment", s.discussion),
	activity("GL-105", "changes", s.review),
	activity("GL-106", "applied", s.suggestion),
	activity("GL-107", "pushed", s.commit),
	activity("GL-108", "again", s.review),
	activity("GL-109", "resolved", s.discussion),
	activity("GL-110", "unresolved", s.discussion),
	activity("GL-111", "approved", s.approvals),
	activity("GL-112", "revoked", s.reset),
	activity("GL-113", "auto", s.system),
	activity("GL-114", "cancel", s.auto),
	activity("GL-115", "merged"),
	activity("GL-116", "deleted", s.branch),
	activity("GL-117", "closed"),
	activity("GL-118", "reopened"),
	activity("GL-119", "issueOpened", s.issue),
	activity("GL-120", "assigned", s.issue),
	activity("GL-121", "label", s.label),
	activity("GL-122", "issueClosed", s.issue),
	activity("GL-123", "locked", s.discussion),
	activity("GL-124", "unlocked", s.discussion),
	activity("GL-126", "startedJob", s.manual),
	activity("GL-127", "passedJob", s.job),
	activity("GL-125", "deployed", s.deployment),
] satisfies Piece[];

const people = [
	piece("people", "GL-130", "Author", s.mr, available("WorkItem.author.name and login"), (r) => (
		<GitLabIdentity actor={x.nia} register={r} />
	)),
	piece("people", "GL-131", "Maintainer", s.role, needed("Project access level"), (r) => (
		<GitLabIdentity actor={x.remy} register={r} />
	)),
	piece("people", "GL-132", "Developer", s.role, needed("Project access level"), (r) => (
		<GitLabIdentity actor={x.sol} register={r} />
	)),
	piece("people", "GL-133", "Group mention", s.discussion, needed("Group handle"), (r) => (
		<GitLabReference register={r} value={{ kind: "mention", name: x.group.handle }} />
	)),
	piece(
		"people",
		"GL-134",
		"Project bot user",
		s.access,
		available("ActivityPerson.kind and person"),
		(r) => <GitLabIdentity actor={x.bot} register={r} />,
	),
	piece(
		"people",
		"GL-135",
		"Reviewers",
		s.review,
		available("WorkItem.reviewers[].user and state"),
		(r) => <GitLabReviewers reviewers={x.ready.reviewers} register={r} />,
		{ compare: "people" },
	),
	piece("people", "GL-136", "Avatar", s.avatar, person, (r) => (
		<span className={cn(css.base, css.row)}>
			{[x.nia, x.remy, x.sol].map((actor) => (
				<GitLabAvatar
					key={actor.handle}
					actor={actor}
					size={r === "native" ? glSize.profile : glSize.icon}
				/>
			))}
		</span>
	)),
	piece("people", "GL-137", "Code Owners", s.rules, ruleFacts, (r) => (
		<GitLabRules rules={x.rules.slice(0, 1)} register={r} />
	)),
] satisfies Piece[];

function ref(
	id: Id,
	label: string,
	value: Reference,
	availability: Availability,
	source = s.markdown,
) {
	return piece("references", id, label, source, availability, (r) => (
		<GitLabReference value={value} register={r} />
	));
}
const references = [
	ref("GL-140", "Merge request", first, available("WorkItem.type and number")),
	ref("GL-141", "Issue", issue, available("WorkItem.type and number")),
	ref("GL-142", "Epic", epic, plan),
	ref(
		"GL-143",
		"Merge request in another project",
		{ ...first, path: x.path },
		available("ActivityWorkReference.repository.name and number"),
	),
	ref(
		"GL-144",
		"Issue in another project",
		{ ...issue, path: x.path },
		available("ActivityWorkReference.repository.name and number"),
	),
	ref("GL-145", "Group epic", { ...epic, path: "harbor" }, plan),
	ref("GL-146", "Commit", patch, available("EvidenceCitation.commit")),
	ref(
		"GL-147",
		"Commit in another project",
		{ ...patch, path: x.path },
		needed("Project-qualified commit"),
	),
	ref(
		"GL-148",
		"User mention",
		{ kind: "mention", name: x.nia.handle },
		available("UserInfo.login"),
	),
	ref("GL-149", "Scoped label", { kind: "label", name: x.priority.name }, labelFacts),
	ref("GL-150", "Milestone", { kind: "milestone", name: x.milestone }, needed("Milestone title")),
	ref("GL-151", "Iteration", { kind: "iteration", name: x.iteration }, needed("Iteration title")),
	ref(
		"GL-152",
		"Snippet",
		{ kind: "snippet", iid: 15, path: x.path },
		needed("Snippet IID and project"),
	),
	ref("GL-153", "Ambiguous issue", { kind: "ambiguous", text: "#87" }, example),
	ref("GL-154", "Unavailable", { kind: "unavailable" }, example, s.role),
	ref("GL-155", "Removed", { kind: "removed" }, available("ItemRef.removedAt"), s.issue),
	piece(
		"references",
		"GL-156",
		"GitLab Self-Managed",
		s.project,
		needed("Instance hostname and project visibility"),
		(r) => (
			<GitLabProject
				register={r}
				host="code.example.org"
				path="harbor/discovery/catalog"
				visibility="Private"
			/>
		),
	),
	piece("references", "GL-157", "Quick actions", s.quick, example, (r) => (
		<div className={cn(css.base, css.panel, r === "compact" && css.dense)}>
			{[
				"/assign me",
				'/label ~"priority::high"',
				'/milestone %"Spring release"',
				"/ready",
				"/done",
			].map((text) => (
				<div className={css.rule} key={text}>
					<span className={css.row}>
						<icon.QuickActions />
						<code className={css.code}>{text}</code>
					</span>
				</div>
			))}
		</div>
	)),
] satisfies Piece[];

const evidence = [
	piece(
		"evidence",
		"GL-180",
		"Resolved thread · collapsed",
		s.discussion,
		threadFacts,
		(r) => <GitLabThread register={r} thread={x.resolved} />,
		wide,
	),
	piece(
		"evidence",
		"GL-181",
		"Merge with caution",
		s.review,
		mergeFacts,
		(r) => (
			<GitLabMergeBox
				register={r}
				box={{ kind: "bypassed", reason: "changes", passed: ["approvals", "dependency"] }}
			/>
		),
		wide,
	),
	piece(
		"evidence",
		"GL-182",
		"Checking mergeability",
		s.check,
		mergeFacts,
		(r) => <GitLabMergeBox register={r} box={{ kind: "checking" }} />,
		wide,
	),
	piece(
		"evidence",
		"GL-160",
		"Inline diff",
		s.changes,
		needed("Verified hunk and file path"),
		(r) => <GitLabDiff diff={x.diff} register={r} />,
		wide,
	),
	piece(
		"evidence",
		"GL-161",
		"Pending comment",
		s.review,
		needed("Unpublished note and line range"),
		(r) => (
			<GitLabNote
				note={{
					...x.comment,
					location: x.diff.location,
					selection: x.diff.selection,
					pending: true,
				}}
				register={r}
			/>
		),
		wide,
	),
	piece(
		"evidence",
		"GL-162",
		"Suggested change",
		s.suggestion,
		suggestion,
		(r) => <GitLabSuggestion suggestion={x.suggestion} register={r} />,
		wide,
	),
	piece(
		"evidence",
		"GL-163",
		"Applied suggestion",
		s.suggestion,
		suggestion,
		(r) => <GitLabSuggestion suggestion={x.applied} register={r} />,
		wide,
	),
	piece(
		"evidence",
		"GL-164",
		"Outdated suggestion",
		s.suggestion,
		suggestion,
		(r) => <GitLabSuggestion suggestion={{ ...x.suggestion, kind: "outdated" }} register={r} />,
		wide,
	),
	piece(
		"evidence",
		"GL-165",
		"Open thread",
		s.discussion,
		threadFacts,
		(r) => <GitLabThread thread={x.thread} register={r} />,
		{ wide: true, compare: "comment" },
	),
	piece(
		"evidence",
		"GL-166",
		"Resolved thread",
		s.discussion,
		threadFacts,
		(r) => <GitLabThread thread={x.resolved} register={r} expanded />,
		wide,
	),
	piece(
		"evidence",
		"GL-167",
		"Your review",
		s.review,
		needed("Pending review, verdict and unpublished comments"),
		(r) => (
			<GitLabPendingReview
				notes={x.pending}
				summary="Trim the search text before tokenizing it."
				verdict="Request changes"
				register={r}
			/>
		),
		wide,
	),
	piece(
		"evidence",
		"GL-168",
		"Edited comment",
		s.discussion,
		note,
		(r) => (
			<GitLabNote
				note={{
					...x.reply,
					edited: "50 minutes ago",
					reactions: [
						{ name: "thumbsup", count: 2 },
						{ name: "thumbsdown", count: 0 },
						{ name: "🎉", count: 1 },
					],
				}}
				register={r}
			/>
		),
		wide,
	),
	piece(
		"evidence",
		"GL-169",
		"Job log",
		s.log,
		example,
		(r) => (
			<GitLabJobTrace
				job={x.failedJob}
				stage="test"
				id={9714}
				log={x.log}
				start={42}
				register={r}
			/>
		),
		{ wide: true, note: "The server doesn’t supply job logs." },
	),
	piece(
		"evidence",
		"GL-170",
		"Test coverage",
		s.coverage,
		needed("Coverage percentage and change from the target branch"),
		(r) => <GitLabCoverage coverage={x.passed.coverage} register={r} />,
	),
	piece(
		"evidence",
		"GL-171",
		"Approval rules",
		s.rules,
		ruleFacts,
		(r) => <GitLabRules rules={x.rules} register={r} />,
		wide,
	),
	piece(
		"evidence",
		"GL-172",
		"All required approvals given",
		s.rules,
		ruleFacts,
		(r) => <GitLabRules rules={x.fulfilled} register={r} />,
		wide,
	),
	piece(
		"evidence",
		"GL-173",
		"Merge blocked",
		s.merge,
		mergeFacts,
		(r) => <GitLabMergeBox box={x.underReview.merge} register={r} />,
		wide,
	),
	piece(
		"evidence",
		"GL-174",
		"Ready to merge",
		s.merge,
		mergeFacts,
		(r) => <GitLabMergeBox box={x.ready.merge} register={r} />,
		wide,
	),
	piece("evidence", "GL-175", "Auto-merge", s.auto, needed("Auto-merge setting and actor"), (r) => (
		<GitLabMergeBox box={{ kind: "auto", by: x.remy }} register={r} />
	)),
	piece(
		"evidence",
		"GL-176",
		"Merge train",
		s.train,
		needed("Train position and target branch"),
		(r) => <GitLabMergeBox box={{ kind: "train", position: 2, target: "main" }} register={r} />,
	),
	piece(
		"evidence",
		"GL-177",
		"Merge commit",
		s.merge,
		needed("Merge actor, time, target branch and commit"),
		(r) => <GitLabMergeBox box={x.merged.merge} register={r} />,
		wide,
	),
	piece(
		"evidence",
		"GL-178",
		"Conflict",
		s.conflicts,
		needed("Conflicting lines and both revisions"),
		(r) => (
			<GitLabDiff
				register={r}
				diff={{
					location: x.diff.location,
					text: '<<<<<<< 87-quoted-search\n  return tokenize(query)\n=======\n  return query.trim().split(" ")\n>>>>>>> main',
				}}
			/>
		),
		wide,
	),
	piece(
		"evidence",
		"GL-179",
		"Code Owners",
		s.rules,
		needed("CODEOWNERS file and branch"),
		(r) => (
			<GitLabDiff
				register={r}
				diff={{ location: ".gitlab/CODEOWNERS", text: "[Search]\n/src/search/ @harbor/search" }}
			/>
		),
		wide,
	),
] satisfies Piece[];

const compositions = [
	piece(
		"compositions",
		"GL-200",
		"Draft merge request",
		s.draft,
		needed("Source and target branches, labels and diff statistics"),
		(r) => <GitLabHeader item={{ ...x.change, phase: "DRAFT" }} register={r} />,
		wide,
	),
	piece(
		"compositions",
		"GL-201",
		"Merge request · Changes requested",
		s.review,
		needed("Branch details, approval rules, pipeline and merge checks"),
		(r) => <GitLabMergeRequest item={x.underReview} register={r} />,
		wide,
	),
	piece(
		"compositions",
		"GL-202",
		"Merge request · Ready to merge",
		s.merge,
		needed("Branch details, approval rules, pipeline and merge checks"),
		(r) => <GitLabMergeRequest item={x.ready} register={r} />,
		wide,
	),
	piece(
		"compositions",
		"GL-203",
		"Merge request · Merged",
		s.mr,
		needed("Merge commit, actor, time and approval rules"),
		(r) => <GitLabMergeRequest item={x.merged} register={r} />,
		wide,
	),
	piece(
		"compositions",
		"GL-204",
		"Pipeline · Failed",
		s.pipeline,
		stageFacts,
		(r) => <GitLabPipeline pipeline={x.failed} register={r} />,
		{ wide: true, compare: "checks" },
	),
	piece(
		"compositions",
		"GL-205",
		"Pipeline · Running",
		s.pipeline,
		stageFacts,
		(r) => <GitLabPipeline pipeline={x.running} register={r} />,
		wide,
	),
	piece(
		"compositions",
		"GL-206",
		"Pipeline · Passed",
		s.pipeline,
		stageFacts,
		(r) => <GitLabPipeline pipeline={x.passed} register={r} />,
		wide,
	),
	piece(
		"compositions",
		"GL-207",
		"Pipeline · Blocked",
		s.manual,
		stageFacts,
		(r) => <GitLabPipeline pipeline={x.blocked} register={r} />,
		{ wide: true, note: "The production job requires a manual start." },
	),
	piece(
		"compositions",
		"GL-208",
		"Epic &5",
		s.epic,
		planFacts,
		(r) => <GitLabPlan item={x.goal} items={[x.related, x.issue]} register={r} />,
		wide,
	),
	piece(
		"compositions",
		"GL-209",
		"Issue #87",
		s.children,
		planFacts,
		(r) => <GitLabPlan item={x.issue} items={[x.parser, x.testTask]} register={r} />,
		wide,
	),
	piece("compositions", "GL-210", "Issue board card", s.board, planFacts, (r) => (
		<GitLabIssueCard item={x.issue} register={r} />
	)),
	piece(
		"compositions",
		"GL-211",
		"Overdue issue",
		s.confidential,
		planFacts,
		(r) => (
			<GitLabRow
				item={{
					...x.issue,
					due: { text: "Due yesterday", overdue: true },
					health: "atRisk",
					confidential: true,
				}}
				register={r}
			/>
		),
		wide,
	),
	piece(
		"compositions",
		"GL-212",
		"Work items",
		s.work,
		planFacts,
		(r) => (
			<div className={cn(css.base, css.panel)}>
				{[x.goal, x.issue, x.parser, x.related, x.testTask].map((item) => (
					<GitLabRow key={item.iid} item={item} register={r} />
				))}
			</div>
		),
		wide,
	),
	piece(
		"compositions",
		"GL-213",
		"Activity",
		s.note,
		activityFacts,
		(r) => <GitLabTimeline events={x.timeline} register={r} />,
		wide,
	),
	piece(
		"compositions",
		"GL-214",
		"Merge request preview",
		s.mr,
		needed("Labels and job references on a single read"),
		(r) => <GitLabPreview {...x.preview} register={r} />,
	),
	piece(
		"compositions",
		"GL-215",
		"Work on a phone",
		s.mr,
		example,
		(r) => (
			<div className={cn(css.base, css.panel, css.phone)}>
				<GitLabRow item={x.merged} register={r} />
				<GitLabRow
					item={{ ...x.issue, phase: "CLOSED", status: "done", health: "onTrack" }}
					register={r}
				/>
				<GitLabRow item={x.testTask} register={r} />
			</div>
		),
		wide,
	),
	piece(
		"compositions",
		"GL-216",
		"Long title and scoped labels",
		s.label,
		example,
		(r) => (
			<GitLabRow
				item={{
					...x.change,
					title:
						"Keep quoted phrases together when a search spans multiple collections and the first word contains a hyphen",
					labels: [x.reviewing, x.waiting, x.priority, x.backend, x.bug, x.help],
				}}
				register={r}
			/>
		),
		wide,
	),
	piece(
		"compositions",
		"GL-217",
		"Right-to-left title",
		s.work,
		example,
		(r) => (
			<div dir="rtl">
				<GitLabRow
					item={{ ...x.issue, title: "الحفاظ على ترتيب الكلمات بين علامتي الاقتباس" }}
					register={r}
				/>
			</div>
		),
		wide,
	),
	piece("compositions", "GL-218", "Unknown status", s.workflow, example, (r) => (
		<Badge value={state("Awaiting translation", icon.QuestionO)} register={r} />
	)),
	piece(
		"compositions",
		"GL-219",
		"Comment preview",
		s.discussion,
		example,
		(r) => (
			<GitLabNote
				note={{
					author: { name: "Hephaestus", handle: "hephaestus", type: "bot" },
					location: "src/search/query.ts · +41",
					text: "The test covers a leading space. Does a trailing space also produce an empty term?",
				}}
				register={r}
			/>
		),
		{ wide: true, note: "Preview of a line comment before posting." },
	),
	piece(
		"compositions",
		"GL-220",
		"Blocked by",
		s.linked,
		needed("Linked work items and relationship type"),
		(r) => (
			<GitLabIssueCard
				item={{ ...x.issue, title: "Document phrase search", iid: 103 }}
				blockedBy={[x.issue]}
				register={r}
			/>
		),
	),
	piece(
		"compositions",
		"GL-221",
		"Merge request dependencies",
		s.dependencies,
		needed("Blocking merge requests and check results"),
		(r) => (
			<div className={cn(css.base, css.sections)}>
				<GitLabHeader
					item={{ ...x.change, iid: 45, title: "Add phrase search to saved queries" }}
					register={r}
				/>
				<div className={css.row}>
					<icon.EntityBlocked className={tone.danger} /> Blocked by{" "}
					<GitLabReference value={first} register={r} /> {x.change.title}
				</div>
				<GitLabMergeBox box={{ kind: "blocked", reasons: ["dependency"] }} register={r} />
			</div>
		),
		wide,
	),
	piece(
		"compositions",
		"GL-222",
		"Job details",
		s.job,
		example,
		(r) => (
			<div className={cn(css.base, css.sections)}>
				<GitLabPipeline pipeline={x.failed} register={r} />
				<GitLabJobTrace
					job={x.failedJob}
					stage="test"
					id={9714}
					log={x.log}
					start={42}
					register={r}
				/>
			</div>
		),
		{ wide: true, note: "The job log is an example excerpt." },
	),
	piece(
		"compositions",
		"GL-223",
		"Discussion on a merge request",
		s.discussion,
		threadFacts,
		(r) => (
			<div className={cn(css.base, css.sections)}>
				<GitLabHeader item={x.change} register={r} />
				<GitLabThread thread={x.resolved} register={r} expanded />
				<GitLabReviewers reviewers={x.ready.reviewers} register={r} />
				<GitLabRules rules={x.fulfilled} register={r} />
				<GitLabMergeBox box={x.ready.merge} register={r} />
			</div>
		),
		wide,
	),
] satisfies Piece[];

export const board = {
	adapter,
	prefix: "GL",
	summary:
		"Follow a search fix from epic &5 and issue #87 through review, a failed job and the merge of !42.",
	pieces: [
		...brand,
		...work,
		...lifecycle,
		...activities,
		...people,
		...references,
		...evidence,
		...compositions,
		...details,
	],
	flows,
} satisfies Board;
