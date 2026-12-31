import type { GitHubDetail } from "@/api/types.gen";
import { openPull } from "@/integrations/items/token-fixtures";
import { issue } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { daysBefore, hoursBefore, minutesBefore } from "@/stories/story-clock";

const web = "https://git.example.org/atlas/web";
const person = (id: number, login: string, title: string) => ({
	id,
	login,
	reference: exampleReference({
		...openPull.origin,
		id: String(id),
		kind: "person",
		title,
		nativeLabel: login,
		url: `https://git.example.org/${login}`,
	}),
});
const author = person(51, "ari-r", "Ari Rowan");
const casey = person(52, "casey", "Casey Park");
const bug = {
	id: 1,
	color: "d73a4a",
	reference: exampleReference({ ...openPull.origin, kind: "scm.label", id: "1", title: "bug" }),
};
const routeEditor = {
	id: 2,
	color: "b8e3ff",
	reference: exampleReference({
		...openPull.origin,
		kind: "scm.label",
		id: "2",
		title: "route editor",
	}),
};
const labels = [bug, routeEditor];
const headSha = "d8be241fd1b37e592f8b1b79782be0f2c4662879";
const routeFile = "src/route-editor/route.ts";
const testFile = "src/route-editor/route.test.ts";
const commit = (sha: string, title: string, hours: number, user?: typeof author) => ({
	sha,
	title,
	authoredAt: hoursBefore(hours),
	author: user,
	url: `${web}/commit/${sha}`,
});
export const mergedBy = casey;
export const mergeCommit = commit(
	"7c31f0a9d2e4b5868790a1b2c3d4e5f60718293a",
	"Save the last stop (#18)",
	1,
	casey,
);
export const milestone = {
	title: "Route editor 2",
	state: "OPEN",
	dueOn: new Date("2027-03-12T08:00:00Z"),
	url: `${web}/milestone/2`,
};
const emptyRoute = {
	id: "1",
	anchor: {
		sha: headSha,
		side: "RIGHT",
		path: routeFile,
		startLine: 23,
		line: 24,
		original: false,
	},
	resolved: true,
} as const;
const question = {
	id: "11",
	createdAt: hoursBefore(3),
	author: casey.reference,
	body: "Can we save an empty route?",
	url: `${web}/pull/18#discussion_r11`,
};
const routeChange = {
	path: routeFile,
	status: "modified",
	additions: 1,
	deletions: 1,
	url: `${web}/pull/18/files#route`,
	partial: false,
	lines: [
		{ oldLine: 22, newLine: 22, text: "export function saveRoute(route: Route) {" },
		{ oldLine: 23, newLine: 23, text: "const stops = route.stops;" },
		{ oldLine: 24, text: "save(trimStops(stops));" },
		{ newLine: 24, text: "save(stops);", url: `${web}/pull/18/files#routeR24` },
		{ oldLine: 25, newLine: 25, text: "}" },
	],
};
/** Every part is present, and the checks, the changes and the threads are at one commit. */
export const pullRequestDetail = {
	work: {
		id: 18,
		type: "PULL_REQUEST",
		state: "OPEN",
		isDraft: false,
		reference: openPull,
		author,
		createdAt: daysBefore(2),
		updatedAt: hoursBefore(1),
		checks: "SUCCESS",
		reviewDecision: "APPROVED",
		requestedTeams: [
			{
				id: 3,
				reference: exampleReference({
					...openPull.origin,
					kind: "team",
					id: "3",
					title: "Transit",
				}),
			},
		],
		reviewers: [{ state: "APPROVED", user: casey }],
	},
	headSha,
	commitUrl: `${web}/commit/${headSha}`,
	changedFiles: 3,
	additions: 5,
	deletions: 4,
	checkRuns: {
		sha: headSha,
		complete: true,
		observedAt: minutesBefore(1),
		runs: [
			{
				name: "Route tests",
				group: "GitHub Actions",
				state: "success",
				finished: true,
				startedAt: minutesBefore(9),
				finishedAt: minutesBefore(7),
				url: `${web}/actions/runs/312/job/1`,
			},
			{
				name: "Lint",
				group: "GitHub Actions",
				state: "success",
				finished: true,
				startedAt: minutesBefore(9),
				finishedAt: minutesBefore(8),
				url: `${web}/actions/runs/312/job/2`,
			},
		],
	},
	sourceBranch: "fix/save-last-stop",
	targetBranch: "main",
	assignees: [author],
	milestone,
	commits: {
		total: 2,
		partial: false,
		commits: [
			commit(
				"31c0de9a75b2f4e6d8091a2b3c4d5e6f70812934",
				"Test the last stop of a route",
				26,
				author,
			),
			commit(headSha, "Save every stop of the route", 3, author),
		],
	},
	merge: { mergeable: true, mergeStateStatus: "CLEAN" },
	labels,
	body: "The route editor dropped the last stop when you saved a route without a return trip. It now saves every stop in the order you added it.\n\n## How to check\n\n1. Add two stops and select **Save route**.\n2. Reload the page. Both stops should still be on the map.",
	discussions: {
		partial: false,
		threads: [
			{
				...emptyRoute,
				comments: [
					question,
					{
						id: "12",
						createdAt: hoursBefore(2),
						author: author.reference,
						body: "The editor checks the stop count.",
						url: `${web}/pull/18#discussion_r12`,
					},
				],
			},
			{
				id: "2",
				anchor: { sha: headSha, side: "RIGHT", path: testFile, line: 3, original: false },
				resolved: false,
				comments: [
					{
						id: "13",
						createdAt: hoursBefore(2),
						author: casey.reference,
						body: "Does this cover a route with a return trip?",
						url: `${web}/pull/18#discussion_r13`,
					},
					{
						id: "14",
						createdAt: hoursBefore(1),
						author: author.reference,
						body: "Not yet. I will add that case before we merge.",
						url: `${web}/pull/18#discussion_r14`,
					},
				],
			},
			{
				id: "3",
				comments: [
					{
						id: "15",
						createdAt: minutesBefore(40),
						author: casey.reference,
						body: "I tried this with a saved route. Both stops are back after a reload.",
						url: `${web}/pull/18#issuecomment-15`,
					},
				],
			},
		],
	},
	changes: {
		baseSha: "26f5611c31d2a7c6e3f0b4a81c9d5e7f20a4b6c8",
		headSha,
		partial: false,
		files: [
			routeChange,
			{
				path: testFile,
				status: "added",
				additions: 4,
				deletions: 0,
				url: `${web}/pull/18/files#test`,
				partial: false,
				lines: [
					{ newLine: 1, text: 'test("keeps the last stop", () => {' },
					{ newLine: 2, text: 'saveRoute(route("Depot", "Harbour"));' },
					{ newLine: 3, text: "expect(saved().stops).toHaveLength(2);" },
					{ newLine: 4, text: "});" },
				],
			},
			{
				path: "src/route-editor/trim-stops.ts",
				status: "removed",
				additions: 0,
				deletions: 3,
				url: `${web}/pull/18/files#trim`,
				partial: false,
				lines: [
					{ oldLine: 1, text: "export function trimStops(stops: Stop[]) {" },
					{ oldLine: 2, text: "return stops.slice(0, -1);" },
					{ oldLine: 3, text: "}" },
				],
			},
		],
	},
} satisfies GitHubDetail;
export const issueDetail = {
	work: {
		id: 41,
		reference: issue,
		type: "ISSUE",
		state: "OPEN",
		isDraft: false,
		author,
		createdAt: hoursBefore(2),
	},
	discussions: { partial: false, threads: [] },
	assignees: [author, casey],
	milestone,
	labels,
	sourceBranch: pullRequestDetail.sourceBranch,
	targetBranch: pullRequestDetail.targetBranch,
	body: "After I save a route and reload the page, the last stop disappears. I can reproduce this with two stops.",
} satisfies GitHubDetail;
/** The tool sent a part of the checks, the changes and the comments, and does not name each author. */
export const partialDetail = {
	...pullRequestDetail,
	checkRuns: {
		...pullRequestDetail.checkRuns,
		complete: false,
		runs: [
			{ name: "Lint", state: "in_progress", finished: false, url: "/relative/check" },
			{ name: "Analysis", state: "unrecognized", finished: false },
		],
	},
	commits: {
		partial: true,
		commits: [
			commit("31c0de9a75b2f4e6d8091a2b3c4d5e6f70812934", "Test the last stop of a route", 26),
		],
	},
	discussions: {
		partial: true,
		threads: [
			{
				...emptyRoute,
				comments: [
					question,
					{ id: "12", createdAt: hoursBefore(1), body: "The editor checks the stop count." },
				],
			},
			{
				id: "2",
				anchor: {
					sha: "1367e92a0c5d4b7e8f6a1b2c3d4e5f60718293a4",
					side: "RIGHT",
					path: routeFile,
					line: 24,
					original: false,
				},
				comments: [
					{
						id: "15",
						createdAt: hoursBefore(3),
						author: { ...casey.reference, availability: "REMOVED" },
						body: "This uses the old editor.",
					},
				],
			},
		],
	},
	changes: {
		...pullRequestDetail.changes,
		partial: true,
		files: [
			routeChange,
			{ path: "assets/route.svg", status: "added", partial: true, lines: [] },
			{
				path: "src/legacy.ts",
				status: "removed",
				partial: false,
				lines: [{ oldLine: 6, text: "save(previous);", url: `${web}/pull/18/files#legacyL6` }],
			},
		],
	},
} satisfies GitHubDetail;
