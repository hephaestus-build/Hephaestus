import type { NativeProps } from "@/domain/integrations/contract/native";
import type { GitHubCommentData } from "@/integrations/github/components/Comment";
import type { GitHubDiffData, GitHubThread } from "@/integrations/github/components/Diff";
import type { GitHubActor } from "@/integrations/github/components/Identity";
import type { GitHubColumn } from "@/integrations/github/examples/Planning";
import type {
	GitHubRun,
	GitHubMergeData,
	GitHubReviewer,
	GitHubWorkflowData,
} from "@/integrations/github/items/pull-request/MergeBox";
import type { GitHubEventData } from "@/integrations/github/items/pull-request/Timeline";
import type { GitHubIssue, GitHubPull } from "@/integrations/github/items/pull-request/Work";

// The mirrored patterns belong to fictional accounts.
function identicon(color: string, rows: readonly string[]) {
	const pixels = rows
		.map((bits, y) =>
			[0, 1, 2, 1, 0]
				.map((index, x) => (bits[index] === "1" ? `M${x + 0.65} ${y + 0.65}h1v1h-1Z` : ""))
				.join(""),
		)
		.join("");
	const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 6.3 6.3"><rect width="7" height="7" fill="#f0f0f0"/><path fill="#${color}" d="${pixels}"/></svg>`;
	return `data:image/svg+xml,${encodeURIComponent(svg)}`;
}
export const author = {
	kind: "person",
	login: "moss-pier",
	avatar: identicon("6795ca", ["101", "111", "010", "110", "101"]),
} satisfies GitHubActor;
export const reviewer = {
	kind: "person",
	login: "dune-lark",
	avatar: identicon("a574b8", ["010", "101", "110", "011", "101"]),
} satisfies GitHubActor;
export const maintainer = {
	kind: "person",
	login: "jetty-fern",
	avatar: identicon("399887", ["101", "010", "111", "011", "110"]),
} satisfies GitHubActor;
export const bot = {
	kind: "bot",
	login: "tidekeeper",
	avatar: identicon("697282", ["111", "010", "101", "111", "010"]),
} satisfies GitHubActor;
export const team = {
	kind: "team",
	login: "harbor-notes/schedules",
	avatar: identicon("db8156", ["001", "011", "101", "010", "111"]),
} satisfies GitHubActor;
export const app = { kind: "app", login: "Harbor Preview" } satisfies GitHubActor;
export const repository = "harbor-notes/timetable";
export const bug = { name: "bug", color: "d73a4a" };
export const help = { name: "help wanted", color: "008672" };
export const docs = { name: "documentation", color: "0075ca" };
export const enhancement = { name: "enhancement", color: "a2eeef" };
export const labels = [
	bug,
	docs,
	{ name: "duplicate", color: "cfd3d7" },
	enhancement,
	{ name: "good first issue", color: "7057ff" },
	help,
	{ name: "invalid", color: "e4e669" },
	{ name: "question", color: "d876e3" },
	{ name: "wontfix", color: "ffffff" },
];
export const types = {
	bug: { name: "Bug", color: "red" },
	task: { name: "Task", color: "gray" },
	feature: { name: "Feature", color: "green" },
	incident: { name: "Incident", color: "orange" },
} as const;
export const issue = {
	kind: "issue",
	number: 317,
	repository,
	state: "OPEN",
	title: "The last ferry disappears at midnight",
	body: "At 00:05 the board skips the 00:20 departure. The printed schedule still lists it under the previous day.",
	author: reviewer.login,
	when: "3 days ago",
	comments: 5,
	type: types.bug,
	labels: [help],
	participants: [author, reviewer],
	assignees: [author],
} satisfies GitHubIssue;
export const subIssues = [
	{
		kind: "issue",
		number: 318,
		title: "Add a trip across midnight",
		repository,
		state: "COMPLETED",
		author: author.login,
		when: "2 days ago",
		type: types.task,
	},
	{
		kind: "issue",
		number: 319,
		title: "Change the printed schedule",
		repository,
		state: "NOT_PLANNED",
		author: author.login,
		when: "2 days ago",
	},
	{
		kind: "issue",
		number: 320,
		title: "Keep the previous service day until 03:00",
		repository,
		state: "OPEN",
		author: author.login,
		when: "yesterday",
		type: types.feature,
	},
] as const satisfies readonly GitHubIssue[];
export const pull = {
	kind: "pull",
	number: 324,
	repository,
	state: "OPEN",
	title: "Keep late ferries on the board after midnight",
	author: author.login,
	when: "yesterday",
	body: "Look up the service day before filtering departures. Fixes #317.",
	head: "fix/night-ferry",
	base: "main",
	commitCount: 3,
	changes: { additions: 5, deletions: 1 },
	files: 3,
	checkCount: 3,
	comments: 4,
	labels: [bug],
	participants: [reviewer, maintainer],
	assignees: [author],
} satisfies GitHubPull;
export const earlierPull = { ...pull, commitCount: 2 } satisfies GitHubPull;
export const draft = {
	...pull,
	state: "DRAFT",
	number: 328,
	title: "Group arrivals by pier",
	head: "by-pier",
	comments: 0,
	body: "",
	labels: [enhancement],
	participants: [author],
} satisfies GitHubPull;
export const merged = { ...pull, state: "MERGED", mergedBy: maintainer.login } satisfies GitHubPull;
export const docFix = {
	...pull,
	state: "MERGED",
	mergedBy: reviewer.login,
	number: 305,
	title: "Explain overnight departures",
	head: "docs/overnight",
	labels: [docs],
	when: "last week",
	comments: 2,
	author: maintainer.login,
} satisfies GitHubPull;
export const project = [
	{
		status: "TODO",
		items: [
			{ kind: "draft", title: "Check the harbor display at low tide", assignees: [reviewer] },
			draft,
		],
	},
	{
		status: "STARTED",
		items: [
			{ ...issue, assignees: [author] },
			{ ...pull, assignees: [author] },
		],
	},
	{ status: "DONE", items: [{ ...docFix, assignees: [maintainer] }] },
] satisfies GitHubColumn[];

export const comment = {
	author: { ...reviewer, role: "Member" },
	when: "yesterday",
	body: "The 00:20 sailing is back. Can we also check the first trip at 03:00?",
	edited: true,
	quote: "Look up the service day before filtering departures.",
	reactions: [
		{ content: "+1", count: 3, viewerHasReacted: true },
		{ content: "eyes", count: 1 },
	],
} satisfies GitHubCommentData;
export const response = {
	author: { ...author, role: "Author" },
	when: "5 hours ago",
	body: "Changed the comparison to < 3. The 03:00 test now passes.",
} satisfies GitHubCommentData;
export const thread = {
	resolution: { resolved: false },
	location: "src/service-day.ts",
	anchor: { side: "NEW", line: 42 },
	comments: [
		{
			author: reviewer,
			when: "6 hours ago",
			body: "The first boat leaves at 03:00. Keep that trip on the new day.",
		},
	] as const,
	suggestion: {
		before: "  const serviceDay = hour <= 3 ? yesterday : today",
		after: "  const serviceDay = hour < 3 ? yesterday : today",
	},
} satisfies GitHubThread;
export const resolved = {
	...thread,
	resolution: { resolved: true, by: author.login },
	outdated: true,
	comments: [...thread.comments, response],
	suggestion: { ...thread.suggestion, applied: true },
} satisfies GitHubThread;
export const diff = {
	location: "src/service-day.ts",
	text: `@@ -40,5 +40,5 @@ function departures(hour) {\n   const today = localDate()\n   const yesterday = previousDate(today)\n-  const serviceDay = today\n+${thread.suggestion.before}\n   return departuresFor(serviceDay)\n }`,
	changes: { additions: 1, deletions: 1 },
	viewed: true,
} satisfies GitHubDiffData;
export const corrected = {
	...diff,
	text: `@@ -42,2 +42,2 @@ function departures(hour) {\n-${thread.suggestion.before}\n+${thread.suggestion.after}\n   return departuresFor(serviceDay)`,
} satisfies GitHubDiffData;
export const log = {
	location: "CI / timetable · Run service day tests",
	startLine: 73,
	text: "Run npm test\n  ✓ 00:20 belongs to the previous day\n  ✗ 03:00 starts the new service day\n    Expected: Tuesday\n    Received: Monday\nError: Process completed with exit code 1.",
	errorLines: [75, 78],
};
export const reviewers = [
	{ actor: reviewer, state: "CHANGES_REQUESTED" },
	{ actor: maintainer, state: "APPROVED" },
	{ actor: team, state: "REQUESTED" },
] satisfies GitHubReviewer[];
export const failing = [
	{ name: "CI / typecheck", state: "SUCCESS", duration: "18s", required: true },
	{ name: "CI / timetable", state: "FAILURE", duration: "42s", required: true },
	{ name: "CI / preview", state: "SKIPPED" },
] as const satisfies readonly GitHubRun[];
export const passed = [
	failing[0],
	{ name: "CI / timetable", state: "SUCCESS", duration: "39s", required: true },
	{ name: "CI / preview", state: "SUCCESS", duration: "1m 12s" },
] as const satisfies readonly GitHubRun[];
export const blocked = {
	decision: "CHANGES_REQUESTED",
	reviewSummary: "dune-lark requested changes.",
	checks: { state: "FAILURE", runs: failing },
	mergeState: "BLOCKED",
	details: "The required timetable check failed.",
} satisfies GitHubMergeData;
export const approved = {
	decision: "APPROVED",
	reviewSummary: "2 approving reviews by reviewers with write access.",
	checks: { state: "SUCCESS", runs: passed },
	mergeState: "CLEAN",
	details: "Merging can be performed automatically.",
} satisfies GitHubMergeData;
function pipeline([build, test, preview]: typeof failing | typeof passed) {
	return [
		{ name: "Build", jobs: [build] },
		{ name: "Test", jobs: [test] },
		{ name: "Deploy", jobs: [preview] },
	];
}
export const workflow = {
	name: "CI",
	number: 691,
	trigger: "pushed",
	actor: author,
	sha: "a53d2b1",
	branch: pull.head,
	state: "FAILURE",
	stages: pipeline(failing),
} satisfies GitHubWorkflowData;
export const rerun = {
	...workflow,
	number: 692,
	sha: "8e9176a",
	state: "SUCCESS",
	stages: pipeline(passed),
} satisfies GitHubWorkflowData;

export const events = [
	{ id: 150, action: "draft", actor: author, when: "yesterday" },
	{ id: 151, action: "labeled", actor: maintainer, label: bug, when: "yesterday" },
	{
		id: 152,
		action: "commits",
		actor: author,
		when: "yesterday",
		commits: [
			{ sha: "eb6e2fc", subject: "Add the midnight sailing to the fixture" },
			{ sha: "a53d2b1", subject: "Keep the night service until 03:00" },
		],
	},
	{ id: 153, action: "ready", actor: author, when: "8 hours ago" },
	{ id: 154, action: "review", actor: author, person: reviewer, when: "8 hours ago" },
	{
		id: 155,
		action: "changes",
		actor: reviewer,
		when: "6 hours ago",
		body: "There is still a boundary case in the new comparison.",
	},
	{
		id: 156,
		action: "commits",
		actor: author,
		when: "5 hours ago",
		commits: [{ sha: "8e9176a", subject: "Start the new day at exactly 03:00" }],
	},
	{ id: 157, action: "again", actor: author, person: reviewer, when: "5 hours ago" },
	{
		id: 158,
		action: "approved",
		actor: reviewer,
		when: "4 hours ago",
		body: "The 00:20 and 03:00 cases both pass.",
	},
	{ id: 159, action: "approved", actor: maintainer, when: "3 hours ago" },
	{ id: 160, action: "queued", actor: maintainer, when: "2 hours ago" },
	{
		id: 161,
		action: "merged",
		actor: maintainer,
		when: "an hour ago",
		sha: "f138f4a",
		base: pull.base,
	},
	{ id: 162, action: "deleted", actor: author, when: "an hour ago", branch: pull.head },
	{ id: 163, action: "deployed", actor: bot, when: "38 minutes ago", name: "production" },
] as const satisfies readonly GitHubEventData[];
export const issueEvents = [
	{ id: 164, action: "opened", actor: reviewer, when: "3 days ago" },
	{ id: 165, action: "assigned", actor: maintainer, person: author, when: "3 days ago" },
	{ id: 166, action: "project", actor: maintainer, name: "Night service", when: "3 days ago" },
	{ id: 167, action: "milestone", actor: maintainer, name: "Winter timetable", when: "3 days ago" },
	{ id: 168, action: "subissue", actor: author, reference: "#318", when: "2 days ago" },
	{ id: 169, action: "linked", actor: author, reference: `${pull.title} #324`, when: "yesterday" },
	{ id: 170, action: "complete", actor: maintainer, when: "an hour ago" },
] as const satisfies readonly GitHubEventData[];
export const otherEvents = [
	{
		id: 171,
		action: "renamed",
		actor: author,
		from: "Night sailings",
		to: pull.title,
		when: "yesterday",
	},
	{
		id: 172,
		action: "forced",
		actor: author,
		branch: pull.head,
		before: "494a2b9",
		after: "a53d2b1",
		when: "yesterday",
	},
	{ id: 173, action: "commented", actor: reviewer, body: comment.body, when: "yesterday" },
	{ id: 174, action: "reviewed", actor: maintainer, when: "yesterday" },
	{ id: 175, action: "dismissed", actor: maintainer, person: reviewer, when: "2 hours ago" },
	{ id: 176, action: "converted", actor: author, when: "yesterday" },
	{ id: 177, action: "remove", actor: maintainer, person: reviewer, when: "yesterday" },
	{ id: 178, action: "enabled", actor: maintainer, when: "3 hours ago" },
	{ id: 179, action: "disabled", actor: author, when: "2 hours ago" },
	{ id: 180, action: "dequeued", actor: bot, when: "2 hours ago" },
	{ id: 181, action: "closed", actor: author, when: "2 hours ago" },
	{ id: 182, action: "restored", actor: author, branch: pull.head, when: "an hour ago" },
	{ id: 183, action: "unlabeled", actor: maintainer, label: help, when: "2 days ago" },
	{ id: 184, action: "declined", actor: maintainer, when: "2 days ago" },
	{ id: 185, action: "duplicate", actor: maintainer, reference: "#317", when: "yesterday" },
	{ id: 186, action: "reopened", actor: reviewer, when: "yesterday" },
	{ id: 187, action: "locked", actor: maintainer, when: "yesterday" },
	{ id: 188, action: "unlocked", actor: maintainer, when: "an hour ago" },
] as const satisfies readonly GitHubEventData[];

const origin = { sourceKey: "harbor", provider: "GITHUB", name: "GitHub", host: "github.com" };
export const previewData = {
	to: {
		availability: "AVAILABLE",
		kind: "github.pull_request",
		id: "change-324",
		origin,
		noun: { one: "pull request", many: "pull requests" },
		title: pull.title,
		nativeLabel: "#324",
		state: { code: "OPEN", name: "Open" },
		place: {
			availability: "AVAILABLE",
			kind: "github.repository",
			id: "harbor-timetable",
			origin,
			noun: { one: "repository", many: "repositories" },
			title: repository,
		},
	},
	facts: {
		people: [
			{
				role: { code: "AUTHOR", name: "Author" },
				person: {
					availability: "AVAILABLE",
					id: "pier",
					origin,
					kind: "person",
					noun: { one: "person", many: "people" },
					nativeLabel: author.login,
				},
			},
		],
		checks: [
			{
				availability: "AVAILABLE",
				id: "timetable",
				origin,
				kind: "scm.check",
				noun: { one: "check", many: "checks" },
				title: "CI / timetable",
				state: { code: "FAILURE", name: "Failure" },
			},
		],
		labels: [
			{
				availability: "AVAILABLE",
				id: "bug",
				origin,
				kind: "scm.label",
				noun: { one: "label", many: "labels" },
				title: bug.name,
			},
		],
	},
} satisfies NativeProps;

export const inbox = [
	{ work: pull, reason: "Review requested", when: "8h", unread: true },
	{ work: issue, reason: "Mentioned", when: "1d", unread: true },
	{ work: docFix, reason: "Subscribed", when: "1w", unread: false },
] as const;
