import type { GitLabDetail } from "@/api/types.gen";
import { merge, sam } from "@/integrations/items/token-fixtures";
import { exampleReference } from "@/stories/integrations/test-data";
import { daysBefore, hoursBefore, minutesBefore } from "@/stories/story-clock";

export const web = "https://code.example.org/atlas/web";
const person = (id: number, login: string, title: string) => ({
	id,
	login,
	reference: {
		...sam,
		id: String(id),
		nativeLabel: login,
		title,
		url: `https://code.example.org/${login}`,
	},
});
export const author = person(7, "sam-l", "Sam Lee");
export const nia = person(42, "nia", "Nia Vale");
export const lee = person(43, "lee", "Lee Park");
export const work = {
	id: 18,
	type: "PULL_REQUEST",
	state: "OPEN",
	isDraft: false,
	reference: merge,
	author,
	createdAt: daysBefore(1),
	updatedAt: hoursBefore(1),
} satisfies GitLabDetail["work"];
export const noThreads = { partial: false, threads: [] };
export const bug = {
	id: 1,
	color: "6941ab",
	reference: exampleReference({
		...merge.origin,
		id: "1",
		kind: "scm.label",
		title: "type::bug",
	}),
};
export const maps = {
	id: 2,
	color: "1f75cb",
	reference: exampleReference({
		...merge.origin,
		id: "2",
		kind: "scm.label",
		title: "group::maps",
	}),
};
export const labels = [bug, maps];
export const headSha = "a1b2c3d4e5f6789012345678901234567890abcd";
export const checkRuns = {
	sha: headSha,
	observedAt: minutesBefore(1),
	complete: true,
	runs: [
		{
			name: "compile",
			group: "build",
			state: "success",
			finished: true,
			startedAt: minutesBefore(9),
			finishedAt: minutesBefore(6),
			url: `${web}/-/jobs/817`,
		},
		{
			name: "map routes",
			group: "test",
			state: "failed",
			finished: true,
			startedAt: minutesBefore(6),
			finishedAt: minutesBefore(4),
			url: `${web}/-/jobs/818`,
		},
		{
			name: "map routes",
			group: "test",
			state: "running",
			finished: false,
			startedAt: minutesBefore(2),
			url: `${web}/-/jobs/819`,
		},
	],
};
export const routeEditorSuite = {
	name: "Route editor",
	total: 14,
	passed: 12,
	failed: 1,
	skipped: 0,
	errors: 1,
};
export const testReport = {
	sha: headSha,
	total: 25,
	passed: 21,
	failed: 2,
	skipped: 1,
	errors: 1,
	partial: false,
	suites: [
		routeEditorSuite,
		{ name: "Map", total: 11, passed: 9, failed: 1, skipped: 1, errors: 0 },
	],
};
export const mapFile = "src/map/load-route.ts";
export const staleRoute = {
	id: "note",
	resolved: false,
	anchor: { sha: headSha, side: "LEFT", line: 17, path: mapFile, original: false },
} as const;
const commit = (sha: string, title: string, hours: number, user?: typeof author) => ({
	sha,
	title,
	authoredAt: hoursBefore(hours),
	author: user,
	url: `${web}/-/commit/${sha}`,
});
export const commits = {
	total: 2,
	partial: false,
	commits: [
		commit(
			"4e7d02b19c55a8f3e6d1b0c94a7f28e35d60b1c2",
			"Read the route ID from the address",
			22,
			author,
		),
		commit(headSha, "Reload the route before the map draws", 2, author),
	],
};
export const milestone = {
	title: "Saved routes",
	state: "OPEN",
	dueOn: new Date("2027-03-12T00:00:00Z"),
	url: `${web}/-/milestones/4`,
};
/** Every part is present, and the jobs, the tests, the changes and the threads are at one commit. */
export const mergeRequestDetail = {
	work: {
		...work,
		checks: "PENDING",
		reviewDecision: "REVIEW_REQUIRED",
		reviewers: [
			{ state: "APPROVED", user: nia },
			{ state: "COMMENTED", user: lee },
		],
	},
	sourceBranch: "routes/restore-on-reload",
	targetBranch: "main",
	pipelineStatus: "running",
	pipelineUrl: `${web}/-/pipelines/492`,
	headSha,
	commitUrl: `${web}/-/commit/${headSha}`,
	changedFiles: 1,
	additions: 1,
	deletions: 1,
	checkRuns,
	testReport,
	assignees: [author],
	milestone,
	commits,
	labels,
	body: "Reloading a saved route used to open a blank map. The editor now reads the route ID from the address before it loads the stops.\n\n## Test plan\n\n- Reload a saved route with three stops.\n- Open the same address in a new tab and check the stop order.",
	discussions: {
		partial: false,
		threads: [
			{
				...staleRoute,
				comments: [
					{
						id: "7",
						author: nia.reference,
						body: "The route might be out of date.",
						createdAt: hoursBefore(3),
						url: `${web}/-/merge_requests/18#note_7`,
					},
					{
						id: "8",
						author: author.reference,
						body: "I added a reload.",
						createdAt: hoursBefore(2),
						url: `${web}/-/merge_requests/18#note_8`,
					},
				],
			},
			{
				id: "overview",
				comments: [
					{
						id: "9",
						author: lee.reference,
						body: "I opened a saved route in a new tab. The stops keep their order.",
						createdAt: minutesBefore(40),
						url: `${web}/-/merge_requests/18#note_9`,
					},
				],
			},
		],
	},
	changes: {
		baseSha: "5b91e28c83d2a7c6e3f0b4a81c9d5e7f20a4b6c8",
		headSha,
		partial: false,
		files: [
			{
				path: mapFile,
				status: "modified",
				additions: 1,
				deletions: 1,
				url: `${web}/-/merge_requests/18/diffs#map`,
				partial: false,
				lines: [
					{ oldLine: 16, newLine: 16, text: "const route = await read(id);" },
					{ oldLine: 17, text: "return route;" },
					{
						newLine: 17,
						text: "return reload(route);",
						url: `${web}/-/merge_requests/18/diffs#map_0_17`,
					},
					{ oldLine: 18, newLine: 18, text: "}" },
				],
			},
		],
	},
} satisfies GitLabDetail;

export const issueDetail = {
	work: {
		...work,
		id: 42,
		type: "ISSUE",
		reference: exampleReference({
			...merge.origin,
			kind: "gitlab.work_item",
			id: "42",
			nativeLabel: "#42",
			place: merge.place,
			title: "The map clears after a reload",
			url: `${web}/-/issues/42`,
			state: { code: "OPEN", name: "Open" },
		}),
	},
	assignees: [nia, lee],
	milestone,
	labels,
	body: "When I reload a saved route, I see an empty map. The address still has the route ID.\n\n1. Save a route with three stops.\n2. Reload the page.\n\nThe stops come back after I open the route list.",
	discussions: {
		partial: false,
		threads: [
			{
				id: "seen",
				comments: [
					{
						id: "3",
						author: nia.reference,
						body: "I see the same on a slow connection. The map draws before the stops arrive.",
						createdAt: hoursBefore(20),
						url: `${web}/-/issues/42#note_3`,
					},
				],
			},
		],
	},
} satisfies GitLabDetail;

/** The tool sent a part of each list, and does not name every author. */
export const partialDetail = {
	...mergeRequestDetail,
	checkRuns: { ...checkRuns, complete: false },
	testReport: { ...testReport, partial: true, suites: [routeEditorSuite] },
	commits: {
		partial: true,
		commits: [
			commit("4e7d02b19c55a8f3e6d1b0c94a7f28e35d60b1c2", "Read the route ID from the address", 22),
		],
	},
	discussions: {
		partial: true,
		threads: [
			{
				...staleRoute,
				comments: [
					{ id: "7", body: "The route might be out of date.", createdAt: hoursBefore(3) },
					{
						id: "8",
						author: { ...author.reference, availability: "REMOVED" },
						body: "I added a reload.",
						createdAt: hoursBefore(2),
					},
				],
			},
		],
	},
	changes: {
		...mergeRequestDetail.changes,
		partial: true,
		files: mergeRequestDetail.changes.files.map((file) => ({ ...file, partial: true })),
	},
} satisfies GitLabDetail;

export const longPath =
	"packages/route-editor/src/features/saved-routes/restore/restore-saved-route-after-reload.ts";
const stages = ["build", "test", "review", "deploy"];
const jobs = [
	"web",
	"api",
	"route-editor-with-a-long-package-name",
	"docs",
	"e2e chromium",
	"e2e firefox",
];
const states = ["success", "failed", "running", "manual", "skipped", "canceled", "pending"];
const moreLabels = [
	["workflow::in review", "8fbc8f"],
	["priority::2", "cc338b"],
	["Category:Saved routes", "428bca"],
	["backend", "e6e6fa"],
	["needs changelog", "ed9121"],
] as const;

/** Many files, jobs, suites and replies, with long names in each. */
export const longDetail = {
	...mergeRequestDetail,
	work: {
		...mergeRequestDetail.work,
		reviewDecision: "CHANGES_REQUESTED",
		reviewers: [
			{ state: "CHANGES_REQUESTED", user: nia },
			{ state: "APPROVED", user: lee },
			{
				state: "REQUESTED",
				user: person(
					51,
					"bartholomew-featherstonehaugh",
					"Bartholomew Featherstonehaugh-Montgomery",
				),
			},
			{ state: "COMMENTED", user: person(52, "kit", "Kit Li") },
		],
	},
	sourceBranch: "routes/restore-every-stop-in-the-original-order-after-the-map-reloads",
	assignees: [author, nia, lee],
	milestone: {
		...milestone,
		title: "Saved routes open in the order in which the rider added the stops",
	},
	commits: {
		total: 140,
		partial: true,
		commits: Array.from({ length: 24 }, (_, index) =>
			commit(
				`${String(index).padStart(2, "0")}7d02b19c55a8f3e6d1b0c94a7f28e35d60b1c2`,
				index === 23
					? `Restore every stop of ${longPath} in the original order after the map reloads`
					: `Restore stop ${index + 1}`,
				72 - index,
				[author, nia, lee][index % 3],
			),
		),
	},
	pipelineStatus: "failed",
	changedFiles: 12,
	additions: 1284,
	deletions: 96,
	labels: [
		...labels,
		...moreLabels.map(([title, color], index) => ({
			id: 10 + index,
			color,
			reference: exampleReference({
				...merge.origin,
				id: String(10 + index),
				kind: "scm.label",
				title,
			}),
		})),
	],
	body: [
		mergeRequestDetail.body,
		"## What changed",
		"The editor waits for `readRoute(id)` before it draws the map. A route without stops opens the empty state.",
		"```ts\nconst route = await readRoute(id);\nif (route.stops.length === 0) return showEmptyRoute();\n```",
		"> A reload must never drop a stop.",
		"| Case | Before | After |\n| --- | --- | --- |\n| Three stops | Blank map | Three stops |\n| No stops | Blank map | Empty state |",
	].join("\n\n"),
	checkRuns: {
		...checkRuns,
		runs: stages.flatMap((group, stage) =>
			jobs.map((job, index) => ({
				name: `${group} ${job}`,
				group,
				state: states[(stage * 3 + index) % states.length] ?? "success",
				finished: (stage * 3 + index) % states.length !== 2,
				startedAt: minutesBefore(40 - stage * 6),
				finishedAt: minutesBefore(38 - stage * 6 - index),
				url: `${web}/-/jobs/${900 + stage * 10 + index}`,
			})),
		),
	},
	testReport: {
		...testReport,
		total: 4812,
		passed: 4761,
		failed: 38,
		skipped: 9,
		errors: 4,
		suites: Array.from({ length: 14 }, (_, index) => ({
			name: `route-editor/features/saved-routes/suite-${index + 1}.spec.ts`,
			total: 340 + index,
			passed: 336 + index,
			failed: index % 4,
			skipped: index % 2,
			errors: index === 3 ? 4 : 0,
		})),
	},
	discussions: {
		partial: false,
		threads: [
			...mergeRequestDetail.discussions.threads,
			{
				id: "resolved",
				resolved: true,
				comments: [
					{
						id: "20",
						author: lee.reference,
						body: "Should the empty state link to **Add a stop**?",
						createdAt: hoursBefore(9),
						url: `${web}/-/merge_requests/18#note_20`,
					},
					{
						id: "21",
						author: author.reference,
						body: "Yes. I added the link in the next commit.",
						createdAt: hoursBefore(8),
						url: `${web}/-/merge_requests/18#note_21`,
					},
				],
			},
			{
				id: "long",
				resolved: false,
				anchor: { sha: headSha, side: "RIGHT", line: 4, path: longPath, original: false },
				comments: Array.from({ length: 9 }, (_, index) => ({
					id: String(30 + index),
					author: [nia, author, lee][index % 3]?.reference,
					body:
						index === 0
							? "This reads the route two times on a cold start.\n\n- once in `restore()`\n- once in the map loader\n\nCan the loader take the route as an argument?"
							: `Reply ${index}: the second read comes from the cache, so the cost is small. I measured it with a throttled connection and a route of ${index * 40} stops.`,
					createdAt: minutesBefore(480 - index * 30),
					url: `${web}/-/merge_requests/18#note_${30 + index}`,
				})),
			},
			{
				id: "outdated",
				outdated: true,
				resolved: false,
				anchor: { sha: "eff06210", side: "RIGHT", line: 2, path: mapFile, original: true },
				comments: [
					{
						id: "50",
						author: nia.reference,
						body: "This line moved in a later commit.",
						createdAt: hoursBefore(12),
						url: `${web}/-/merge_requests/18#note_50`,
					},
				],
			},
		],
	},
	changes: {
		...mergeRequestDetail.changes,
		files: [
			...mergeRequestDetail.changes.files,
			{
				path: longPath,
				status: "added",
				additions: 48,
				deletions: 0,
				url: `${web}/-/merge_requests/18/diffs#restore`,
				partial: false,
				lines: Array.from({ length: 48 }, (_, index) => ({
					newLine: index + 1,
					text:
						index === 3
							? "export async function restoreSavedRouteAfterReload(address: URL, cache: RouteCache, loader: MapLoader): Promise<SavedRoute | undefined> {"
							: `\tconst step${index} = await loader.step(${index});`,
				})),
			},
			{
				path: "src/map/legacy-restore.ts",
				status: "deleted",
				additions: 0,
				deletions: 3,
				url: `${web}/-/merge_requests/18/diffs#legacy`,
				partial: false,
				lines: [
					{ oldLine: 1, text: "export function legacyRestore() {" },
					{ oldLine: 2, text: "\treturn undefined;" },
					{ oldLine: 3, text: "}" },
				],
			},
			{
				path: "docs/images/route-editor.png",
				status: "modified",
				url: `${web}/-/merge_requests/18/diffs#image`,
				partial: false,
				lines: [],
			},
			...Array.from({ length: 8 }, (_, index) => ({
				path: `src/routes/stops/stop-${index + 1}.ts`,
				status: index === 7 ? "renamed" : "modified",
				additions: 2,
				deletions: 1,
				partial: false,
				lines: [
					{ oldLine: 10, newLine: 10, text: "export function stop() {" },
					{ oldLine: 11, text: `\treturn ${index};` },
					{ newLine: 11, text: `\tconst order = ${index};` },
					{ newLine: 12, text: "\treturn order;" },
					{ oldLine: 12, newLine: 13, text: "}" },
				],
			})),
		],
	},
} satisfies GitLabDetail;
