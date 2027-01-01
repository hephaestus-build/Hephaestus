import type { NativeProps } from "@/domain/integrations/contract/native";
import type { Activity } from "@/integrations/gitlab/components/Activity";
import type { Diff } from "@/integrations/gitlab/components/Diff";
import type { Actor } from "@/integrations/gitlab/components/Identity";
import type { LabelInfo } from "@/integrations/gitlab/components/Label";
import type { Note } from "@/integrations/gitlab/components/Note";
import type { IssueList } from "@/integrations/gitlab/items/issue/IssueList";
import type { Relation } from "@/integrations/gitlab/items/issue/LinkedItems";
import type { Task } from "@/integrations/gitlab/items/issue/TaskList";
import type { ChangedFile } from "@/integrations/gitlab/items/pull-request/ChangedFiles";
import type { Deployment } from "@/integrations/gitlab/items/pull-request/Deployment";
import type { Reviewer } from "@/integrations/gitlab/items/pull-request/GitLabReviewers";
import type { Job, Pipeline, Stage } from "@/integrations/gitlab/items/pull-request/pipeline-state";
import type {
	ApprovalRule,
	Thread,
	Suggestion,
} from "@/integrations/gitlab/items/pull-request/Review";
import type { TestReport } from "@/integrations/gitlab/items/pull-request/TestReport";
import type { PipelineTests } from "@/integrations/gitlab/items/pull-request/Tests";
import type { Change, Plan } from "@/integrations/gitlab/items/pull-request/Work";

export const nia = { name: "Nia Vale", handle: "nia-v" } satisfies Actor;
export const remy = { name: "Remy Ives", handle: "remy", role: "Maintainer" } satisfies Actor;
export const sol = { name: "Sol Neri", handle: "sol-n", role: "Developer" } satisfies Actor;
export const group = { name: "Search", handle: "harbor/search", type: "group" } satisfies Actor;
export const bot = { name: "Review apps", handle: "review-apps-bot", type: "bot" } satisfies Actor;
export const path = "harbor/catalog";
export const branch = "87-quoted-search";
export const sha = "cc784f29";
export const original = "bb73e222";
export const priority = { name: "priority::high", color: "dc143c" } satisfies LabelInfo;
export const reviewing = { name: "workflow::in review", color: "6699cc" } satisfies LabelInfo;
export const backend = { name: "backend", color: "1f75cb" } satisfies LabelInfo;
export const help = { name: "help wanted", color: "009966" } satisfies LabelInfo;
export const bug = { name: "type::bug", color: "9400d3" } satisfies LabelInfo;
export const waiting = { name: "waiting::deployment", color: "ed9121" } satisfies LabelInfo;
export const milestone = "Spring release";
export const iteration = "Discovery • Week 3";
export const goal = {
	kind: "epic",
	iid: 5,
	title: "Make catalog search predictable",
	author: remy,
	age: "3 weeks ago",
	path: "harbor",
	phase: "OPEN",
	health: "onTrack",
	milestone,
	assignee: nia,
} satisfies Plan;
export const issue = {
	kind: "issue",
	iid: 87,
	title: "Keep words inside quotes together",
	author: sol,
	age: "3 days ago",
	path,
	phase: "OPEN",
	weight: 3,
	labels: [bug, priority, reviewing],
	assignee: nia,
	health: "attention",
	status: "active",
	comments: 4,
	iteration,
	milestone,
	due: { text: "Due tomorrow", overdue: false },
} satisfies Plan;
export const related = {
	kind: "issue",
	iid: 82,
	title: "Explain phrase search below the search field",
	author: nia,
	age: "1 week ago",
	path,
	phase: "CLOSED",
	weight: 2,
	status: "done",
	comments: 2,
	assignee: sol,
} satisfies Plan;
export const parser = {
	kind: "task",
	iid: 88,
	title: "Use the tokenizer for quoted terms",
	author: nia,
	age: "2 days ago",
	path,
	phase: "CLOSED",
	assignee: nia,
} satisfies Plan;
export const testTask = {
	...parser,
	iid: 89,
	title: "Cover spaces before the first quote",
	phase: "OPEN",
} satisfies Plan;

export const failedJob = { name: "search:unit", result: "failed", duration: "18s" } satisfies Job;
const build = {
	name: "build",
	result: "success",
	jobs: [
		{ name: "catalog", result: "success" },
		{ name: "worker", result: "success" },
	],
} satisfies Stage;
const test = {
	name: "test",
	result: "success",
	jobs: [
		{ name: "lint", result: "success" },
		{ name: "search:unit", result: "success" },
		{ name: "search:e2e", result: "success" },
	],
} satisfies Stage;
const deploy = {
	name: "deploy",
	result: "success",
	jobs: [
		{ name: "review", result: "success" },
		{ name: "stop review", result: "manual" },
	],
} satisfies Stage;
export const passed = {
	id: 1843,
	ref: branch,
	sha,
	source: "Merge request",
	result: "success",
	duration: "2m 19s",
	coverage: { percent: 94.21, change: 1.04 },
	stages: [build, test, deploy],
} satisfies Pipeline;
export const failed = {
	...passed,
	id: 1842,
	sha: original,
	result: "failed",
	duration: "1m 22s",
	coverage: undefined,
	stages: [
		build,
		{
			name: "test",
			result: "failed",
			jobs: [
				{ name: "lint", result: "success" },
				failedJob,
				{ name: "search:e2e", result: "success" },
			],
		},
		{ name: "deploy", result: "skipped", jobs: [{ name: "review", result: "skipped" }] },
	],
} satisfies Pipeline;
export const running = {
	...passed,
	result: "running",
	duration: undefined,
	coverage: undefined,
	stages: [
		build,
		{
			name: "test",
			result: "running",
			jobs: [
				{ name: "lint", result: "warning" },
				{ name: "search:unit", result: "success" },
				{ name: "search:e2e", result: "running" },
			],
		},
		{
			name: "deploy",
			result: "created",
			jobs: [
				{ name: "review", result: "created" },
				{ name: "stop review", result: "manual" },
			],
		},
	],
} satisfies Pipeline;
export const blocked = {
	...passed,
	id: 1844,
	ref: "main",
	sha: "8eda2393",
	source: "Branch",
	result: "blocked",
	duration: undefined,
	coverage: undefined,
	stages: [
		build,
		test,
		{ name: "deploy", result: "blocked", jobs: [{ name: "production", result: "manual" }] },
	],
} satisfies Pipeline;
export const log = {
	text: '$ run-tests search\nFAIL  search/query.test.ts\n  keeps leading spaces out of results\n  Expected: ["blue sky"]\n  Received: ["", "blue sky"]\nTests: 1 failed, 37 passed\nERROR: Job failed: exit code 1',
};

export const reviewers = [
	{ actor: remy, verdict: "CHANGES_REQUESTED" },
	{ actor: sol, verdict: "APPROVED" },
] satisfies Reviewer[];
export const rules = [
	{ name: "Code Owners", path: "/src/search/", required: 1, approvedBy: [], eligible: [group] },
	{ name: "Quality", required: 1, approvedBy: [sol] },
	{ name: "Documentation", required: 0, approvedBy: [] },
] satisfies ApprovalRule[];
export const fulfilled = rules.map((rule) =>
	rule.path === undefined ? rule : { ...rule, approvedBy: [remy] },
);
export const change = {
	kind: "mergeRequest",
	iid: 42,
	title: "Preserve quoted phrases in search",
	path,
	author: nia,
	age: "4 hours ago",
	phase: "OPEN",
	source: branch,
	target: "main",
	labels: [backend, reviewing],
	comments: 3,
	additions: 18,
	deletions: 6,
} satisfies Change;
export const underReview = {
	...change,
	pipeline: failed,
	reviewers,
	rules,
	merge: { kind: "blocked", reasons: ["approvals", "changes", "discussions", "pipeline"] },
} satisfies Change;
export const ready = {
	...change,
	pipeline: passed,
	reviewers: [
		{ actor: remy, verdict: "APPROVED" },
		{ actor: sol, verdict: "APPROVED" },
	],
	rules: fulfilled,
	merge: { kind: "ready", squash: true, deleteSource: true, commits: 2, target: "main" },
} satisfies Change;
export const merged = {
	...ready,
	phase: "MERGED",
	labels: [backend],
	merge: {
		kind: "merged",
		by: remy,
		sha: blocked.sha,
		target: "main",
		age: "18 minutes ago",
		deleted: true,
		squashed: true,
		closes: issue.iid,
		pipeline: blocked,
	},
} satisfies Change;

export const diff = {
	location: "src/search/query.ts",
	selection: { side: "NEW", startLine: 41, endLine: 41 },
	text: '@@ -40,3 +40,3 @@\n export function terms(query: string) {\n-  return query.split(" ")\n+  return tokenize(query)\n }',
} satisfies Diff;
export const suggestion = {
	offsets: { old: diff.selection.startLine, next: diff.selection.startLine },
	kind: "proposed",
	diff: { text: "-  return tokenize(query)\n+  return tokenize(query.trim())" },
} satisfies Suggestion;
export const applied = { ...suggestion, kind: "applied", by: nia, sha } satisfies Suggestion;
export const comment = {
	author: remy,
	age: "2 hours ago",
	text: 'A space before "blue sky" adds an empty term. Can we trim the query first?',
};
export const thread = {
	diff,
	comment,
	suggestion,
	replies: [],
	resolution: "open",
} satisfies Thread;
export const reply = {
	author: nia,
	age: "1 hour ago",
	text: "Applied. The test now covers leading spaces too.",
	reactions: [{ name: "thumbsup", count: 1 }],
};
export const resolved = {
	...thread,
	suggestion: applied,
	replies: [reply],
	resolution: { by: applied.by, age: reply.age },
} satisfies Thread;
export const trailingComment = {
	author: remy,
	location: "search/query.test.ts",
	selection: { side: "NEW", startLine: 18, endLine: 21 },
	text: "Could we also cover a trailing space?",
} satisfies Note;
export const pending = [
	{ ...comment, location: diff.location, selection: diff.selection },
	trailingComment,
] satisfies Note[];

const production = { name: "production", pipeline: blocked.id };
export const events = {
	opened: {
		actor: nia,
		action: "opened",
		age: change.age,
		target: { kind: "mergeRequest", iid: change.iid },
	},
	draft: { actor: nia, action: "draft", age: "4 hours ago" },
	ready: { actor: nia, action: "ready", age: "3 hours ago" },
	assigned: {
		actor: remy,
		action: "assigned",
		age: "3 days ago",
		target: { kind: "mention", name: nia.handle },
	},
	label: { actor: sol, action: "label", age: "3 days ago", label: priority },
	requested: {
		actor: nia,
		action: "requested",
		age: "3 hours ago",
		target: { kind: "mention", name: remy.handle },
	},
	comment: {
		actor: remy,
		action: "comment",
		age: comment.age,
		target: { kind: "commit", sha: original },
	},
	changes: { actor: remy, action: "changes", age: "2 hours ago" },
	pushed: {
		actor: nia,
		action: "pushed",
		age: "1 hour ago",
		target: { kind: "commit", sha },
		message: "Trim whitespace before tokenizing",
	},
	applied: { actor: nia, action: "applied", age: "1 hour ago", target: { kind: "commit", sha } },
	resolved: { actor: resolved.resolution.by, action: "resolved", age: resolved.resolution.age },
	unresolved: { actor: remy, action: "unresolved", age: "44 minutes ago" },
	again: {
		actor: nia,
		action: "again",
		age: "55 minutes ago",
		target: { kind: "mention", name: remy.handle },
	},
	approved: { actor: remy, action: "approved", age: "40 minutes ago" },
	revoked: { actor: remy, action: "revoked", age: "39 minutes ago" },
	auto: { actor: remy, action: "auto", age: "35 minutes ago", target: { kind: "commit", sha } },
	cancel: { actor: remy, action: "cancel", age: "33 minutes ago" },
	merged: {
		actor: remy,
		action: "merged",
		age: merged.merge.age,
		target: { kind: "mergeRequest", iid: change.iid },
	},
	deleted: {
		actor: remy,
		action: "deleted",
		age: "18 minutes ago",
		target: { kind: "branch", name: branch },
	},
	closed: { actor: nia, action: "closed", age: "2 hours ago" },
	reopened: { actor: nia, action: "reopened", age: "1 hour ago" },
	issueOpened: {
		actor: sol,
		action: "issueOpened",
		age: issue.age,
		target: { kind: "issue", iid: issue.iid },
	},
	issueClosed: {
		actor: remy,
		action: "issueClosed",
		age: "18 minutes ago",
		target: { kind: "mergeRequest", iid: change.iid },
	},
	locked: { actor: remy, action: "locked", age: "12 minutes ago" },
	unlocked: { actor: remy, action: "unlocked", age: "8 minutes ago" },
	startedJob: { actor: remy, action: "startedJob", job: production, age: "9 minutes ago" },
	passedJob: { actor: bot, action: "passedJob", job: production, age: "6 minutes ago" },
	deployed: {
		actor: bot,
		action: "deployed",
		age: "6 minutes ago",
		target: { kind: "environment", name: "production" },
	},
} satisfies Record<string, Activity>;

export const timeline = [
	events.issueOpened,
	events.assigned,
	events.label,
	events.opened,
	events.draft,
	events.ready,
	events.requested,
	{ ...events.comment, thread: resolved },
	events.changes,
	events.applied,
	events.resolved,
	events.pushed,
	events.again,
	events.approved,
	events.auto,
	events.merged,
	events.deleted,
	{ ...events.issueClosed, message: "Closes #87" },
	events.startedJob,
	events.passedJob,
	events.deployed,
] satisfies Activity[];

const origin = {
	sourceKey: "harbor",
	provider: "GITLAB",
	name: "GitLab",
	host: "code.example.org",
};
export const preview = {
	to: {
		availability: "AVAILABLE",
		origin,
		kind: "gitlab.merge_request",
		id: "change-42",
		noun: { one: "merge request", many: "merge requests" },
		title: change.title,
		nativeLabel: "!42",
		state: { code: "OPEN", name: "Open" },
		place: {
			availability: "AVAILABLE",
			origin,
			kind: "gitlab.project",
			id: "catalog",
			noun: { one: "project", many: "projects" },
			nativeLabel: path,
		},
	},
	facts: {
		people: [
			{
				role: { code: "REVIEWER", name: "Reviewer" },
				person: {
					availability: "AVAILABLE",
					origin,
					kind: "person",
					id: remy.handle,
					title: remy.name,
					nativeLabel: `@${remy.handle}`,
					noun: { one: "person", many: "people" },
				},
			},
		],
		checks: [
			{
				availability: "AVAILABLE",
				origin,
				kind: "scm.check",
				id: "unit",
				title: failedJob.name,
				noun: { one: "job", many: "jobs" },
				state: { code: "FAILURE", name: "Failed" },
			},
		],
		labels: [
			{
				availability: "AVAILABLE",
				origin,
				kind: "scm.label",
				id: "label-backend",
				title: backend.name,
				noun: { one: "label", many: "labels" },
			},
		],
	},
} satisfies NativeProps;

export const files = [
	{ path: diff.location, kind: "modified", viewed: false, additions: 7, deletions: 6 },
	{ path: "search/query.test.ts", kind: "modified", viewed: true, additions: 11, deletions: 0 },
] satisfies ChangedFile[];
export const failedTest = {
	name: "keeps leading spaces out of results",
	file: "search/query.test.ts",
	job: failedJob.name,
	duration: "0.02s",
	message: 'Expected: ["blue sky"]\nReceived: ["", "blue sky"]',
};
const unitTests = { failed: 1, errors: 0, passed: 37, skipped: 0, duration: "12.43s" };
export const pipelineTests = {
	...unitTests,
	jobs: [{ ...unitTests, name: failedJob.name }],
} satisfies PipelineTests;
export const report = {
	baseline: "main",
	total: 38,
	passed: 37,
	changes: [{ ...failedTest, result: "failed" }],
} satisfies TestReport;
export const unpaired = {
	total: 38,
	passed: 37,
	changes: [{ ...failedTest, result: "unknown" }],
} satisfies TestReport;
export const shipped = {
	...blocked,
	result: "success",
	duration: "2m 34s",
	stages: [
		build,
		test,
		{
			name: "deploy",
			result: "success",
			jobs: [{ name: "production", result: "success", duration: "1m 21s" }],
		},
	],
} satisfies Pipeline;
export const deployment = {
	id: 306,
	ref: shipped.ref,
	sha: shipped.sha,
	by: remy,
	age: "6 minutes ago",
	result: "success",
} satisfies Deployment;
export const previous = {
	...deployment,
	id: 305,
	sha: "7a5921af",
	by: nia,
	age: "2 days ago",
} satisfies Deployment;
export const rollback = {
	...previous,
	id: 307,
	age: "Just now",
	by: remy,
	rollbackTo: previous.id,
} satisfies Deployment;
export const tasks = [
	{ text: parser.title, done: true, reference: { kind: parser.kind, iid: parser.iid } },
	{ text: testTask.title, done: false, reference: { kind: testTask.kind, iid: testTask.iid } },
] satisfies Task[];
export const links = [
	{ relation: "Blocks", item: { ...issue, title: "Document phrase search", iid: 103 } },
	{ relation: "Relates to", item: related },
] satisfies Relation[];
export const lists = [
	{ title: "Open", items: [{ ...testTask, labels: [backend] }] },
	{ title: reviewing, items: [{ ...issue, labels: [bug, priority] }] },
	{ title: "Closed", items: [related, parser] },
] satisfies IssueList[];
export const evidence = {
	to: preview.to,
	facts: {
		people: [
			{
				role: { code: "COMMENT_AUTHOR", name: "Author" },
				person: {
					availability: "AVAILABLE",
					origin,
					kind: "person",
					id: remy.handle,
					title: remy.name,
					nativeLabel: "remy",
					noun: { one: "person", many: "people" },
				},
			},
		],
		at: new Date("2026-03-16T08:13:00Z"),
		evidence: { kind: "comment", text: comment.text, diff },
	},
} satisfies NativeProps;
export const testDiff = {
	location: trailingComment.location,
	selection: trailingComment.selection,
	text: '@@ -17,1 +17,5 @@\n describe("search", () => {\n+  it("keeps leading spaces out of results", () => {\n+    const terms = search(\'  "blue sky"\')\n+    expect(terms).toEqual(["blue sky"])\n+  })',
} satisfies Diff;
