import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { openPull } from "@/integrations/items/token-examples";
import { issue } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore, minutesBefore } from "@/stories/story-clock";
import { WorkContent, WorkSidebar, type WorkContentProps } from "./WorkContent";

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
const detail = {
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
} satisfies WorkContentProps["detail"];
const noThreads = { partial: false, threads: [] };

const meta = preview.meta({
	component: WorkContent,
	args: { detail, level: 2 },
	parameters: { layout: "padded" },
});
/** The side column as it stands below the content on a narrow page. */
const stacked = ({ detail: shown, level, afterSummary }: WorkContentProps) => (
	<div className="grid gap-6">
		<WorkContent detail={shown} level={level} afterSummary={afterSummary} />
		<WorkSidebar detail={shown} level={level} />
	</div>
);
const sidebar = ({ detail: shown, level }: WorkContentProps) => (
	<WorkSidebar detail={shown} level={level} />
);

export const PullRequest = meta.story({
	args: { afterSummary: <h2>Practice feedback</h2> },
	play: async ({ canvas }) => {
		const feedback = canvas.getByRole("heading", { name: "Practice feedback" });
		await expect(canvas.getByText("All checks have passed")).toAppearBefore(feedback);
		await expect(canvas.getByText("Changes approved")).toAppearBefore(feedback);
		await expect(canvas.getByText("3 files changed")).toAppearBefore(feedback);
		await expect(canvas.getByText("Ari Rowan")).toAppearBefore(feedback);
		await expect(feedback).toAppearBefore(canvas.getByRole("heading", { name: "Description" }));
		await expect(canvas.getByText("Ari Rowan").closest("[data-agent-hidden]")).not.toBeNull();
		await expect(
			await canvas.findByRole("heading", { name: "How to check", level: 3 }),
		).toBeVisible();
		await expect(canvas.queryByText("Route tests")).toBeNull();
		await expect(canvas.queryByText("bug")).toBeNull();
	},
});
export const Sidebar = meta.story({
	render: sidebar,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Reviewers", level: 2 })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Casey Park/u })).toHaveAttribute(
			"href",
			"https://git.example.org/casey",
		);
		await expect(canvas.getByTitle("Approved")).toBeVisible();
		await expect(canvas.getByText("Transit")).toBeVisible();
		const reviewers = canvas.getByRole("heading", { name: "Reviewers" });
		const tags = canvas.getByRole("heading", { name: "Labels" });
		await expect(reviewers).toAppearBefore(tags);
		await expect(canvas.getByText("route editor")).toBeVisible();
		await expect(tags).toAppearBefore(canvas.getByRole("heading", { name: "Checks" }));
		await expect(canvas.getByText("2 successful checks")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Route tests/u })).toHaveAttribute(
			"href",
			`${web}/actions/runs/312/job/1`,
		);
		await expect(canvas.getByText("Successful in 2 min")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /d8be241/u })).toHaveAttribute(
			"href",
			detail.commitUrl,
		);
		await expect(canvas.getByRole("button", { name: "Copy checked commit hash" })).toBeVisible();
		await expect(canvas.queryByText("Latest commit")).toBeNull();
		const checked = canvas.getByText("1 minute ago");
		await expect(checked.closest("time")?.title).not.toMatch(/:\d\d:\d\d/u);
	},
});
export const PartialChecks = meta.story({
	render: sidebar,
	args: {
		level: 3,
		detail: {
			...detail,
			commitUrl: undefined,
			checkRuns: {
				...detail.checkRuns,
				complete: false,
				runs: [
					{ name: "Lint", state: "in_progress", finished: false, url: "/relative/check" },
					{ name: "Analysis", state: "unrecognized", finished: false },
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Checks", level: 3 })).toBeVisible();
		await expect(canvas.getByText("Some checks may be missing.")).toBeVisible();
		await expect(canvas.getByText("1 pending check")).toBeVisible();
		await expect(canvas.getByText("In progress")).toBeVisible();
		await expect(canvas.getByText("State unknown")).toBeVisible();
		await expect(canvas.getByText("Lint").closest("a")).toBeNull();
		await expect(canvas.getByText("d8be241").closest("a")).toBeNull();
	},
});
export const EarlierChecks = meta.story({
	render: sidebar,
	args: {
		detail: {
			...detail,
			checkRuns: { ...detail.checkRuns, sha: "1367e92a0c5d4b7e8f6a1b2c3d4e5f60718293a4" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Latest commit")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /d8be241/u })).toHaveAttribute(
			"href",
			detail.commitUrl,
		);
		await expect(canvas.getByText("1367e92").closest("a")).toBeNull();
	},
});
export const HiddenReviewerAndLabel = meta.story({
	render: sidebar,
	args: {
		detail: {
			...detail,
			checkRuns: undefined,
			headSha: undefined,
			labels: [
				bug,
				{ ...routeEditor, reference: { ...routeEditor.reference, availability: "REMOVED" } },
			],
			work: {
				...detail.work,
				reviewers: [
					...detail.work.reviewers,
					{
						state: "COMMENTED",
						user: { id: 53, login: "private", reference: { availability: "UNAVAILABLE" } },
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Casey Park")).toBeVisible();
		await expect(canvas.queryByText("private")).toBeNull();
		await expect(canvas.getByText("bug")).toBeVisible();
		await expect(canvas.queryByText("route editor")).toBeNull();
		await expect(canvas.queryByRole("heading", { name: "Checks" })).toBeNull();
	},
});
export const PartialCounts = meta.story({
	args: {
		detail: {
			...detail,
			changes: undefined,
			changedFiles: undefined,
			additions: undefined,
			deletions: 0,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("−0")).toBeVisible();
		await expect(canvas.queryByText("+0")).toBeNull();
	},
});
const issueDetail = {
	work: {
		id: 41,
		reference: issue,
		type: "ISSUE",
		state: "OPEN",
		isDraft: false,
		author,
		createdAt: hoursBefore(2),
	},
	discussions: noThreads,
	labels,
	sourceBranch: detail.sourceBranch,
	targetBranch: detail.targetBranch,
	body: "After I save a route and reload the page, the last stop disappears. I can reproduce this with two stops.",
} satisfies WorkContentProps["detail"];
export const Issue = meta.story({
	render: stacked,
	args: { detail: issueDetail, level: 3 },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(detail.sourceBranch)).toBeNull();
		await expect(canvas.queryByText(detail.targetBranch)).toBeNull();
		await expect(canvas.getByRole("heading", { name: "Labels", level: 3 })).toBeVisible();
		await expect(canvas.getByText("bug")).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Reviewers" })).toBeNull();
	},
});
export const Reflow = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	render: stacked,
	args: {
		detail: {
			...detail,
			headSha: "d8be241",
			checkRuns: {
				...detail.checkRuns,
				runs: [
					{
						name: "test-route-saves-on-a-slow-or-intermittent-connection",
						state: "failure",
						finished: true,
					},
				],
			},
			sourceBranch: "fix/keep-the-last-stop-when-reloading-a-saved-route-without-a-return-trip",
			work: { ...detail.work, checks: "FAILURE", reviewDecision: "CHANGES_REQUESTED" },
		},
		level: 3,
	},
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("heading", { name: "How to check", level: 4 }),
		).toBeVisible();
		await expect(canvas.getByText(headSha).closest("a")).toBeNull();
		await expect(canvas.getByRole("link", { name: /^d8be241 /u })).toHaveAttribute(
			"href",
			detail.commitUrl,
		);
		await expectNoPageOverflow();
	},
});
export const SourceOnly = meta.story({
	args: {
		detail: {
			work: { id: 18, type: "PULL_REQUEST", reference: openPull, state: "OPEN", isDraft: false },
			discussions: noThreads,
			labels: [],
			sourceBranch: detail.sourceBranch,
		},
		level: 3,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Source branch")).toBeVisible();
		await expect(canvas.queryByText("→")).toBeNull();
	},
});
export const Removed = meta.story({
	render: stacked,
	args: {
		afterSummary: <h2>Practice feedback</h2>,
		detail: {
			...detail,
			work: { ...detail.work, reference: { ...openPull, availability: "REMOVED" } },
		},
	},
	play: async ({ canvasElement }) => {
		await expect(canvasElement.textContent).toBe("");
	},
});

export const FilesChanged = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: stacked,
	args: { detail },
	play: async ({ canvas }) => {
		const section = canvas.getByRole("region", { name: "Files changed" });
		await expect(section).toHaveTextContent(
			/save\(stops\);.*New lines 23–24.*Resolved.*casey.*3 hours ago.*Can we save an empty route.*ari-r.*2 hours ago.*The editor checks the stop count.*route\.test\.ts.*toHaveLength\(2\);.*Unresolved.*Does this cover a route with a return trip.*Not yet.*trim-stops/u,
		);
		await expect(section.querySelector('a[href$="#discussion_r11"]')).toBeVisible();
		const discussion = within(canvas.getByRole("region", { name: "Discussion" }));
		await expect(discussion.getByText("casey")).toBeVisible();
		await expect(discussion.getByText(/^I tried this with a saved route/u)).toBeVisible();
		const time = discussion.getByText("40 minutes ago");
		await expect(time.closest("a")).toHaveAttribute("href", `${web}/pull/18#issuecomment-15`);
		await expect(time.closest("time")?.title).toMatch(/^\w{3} \d+, \d{4}, \d+:\d\d [AP]M UTC$/u);
		await expect(canvas.queryByText("Only some comments are available.")).toBeNull();
		await expect(canvas.queryByText("Only some changes are available.")).toBeNull();
		await expect(canvas.queryByText("Some lines are unavailable.")).toBeNull();
		await expect(canvas.queryByText(/account$/u)).toBeNull();
		const line = section.querySelector(`a[href="${web}/pull/18/files#routeR24"]`);
		await expect(line).toHaveTextContent("24");
		if (!line?.firstChild) {
			throw new Error("Missing linked line number");
		}
		const digits = document.createRange();
		digits.selectNodeContents(line.firstChild);
		await expect(digits.getClientRects()).toHaveLength(1);
		await expect(
			canvas.getByRole("link", { name: /src\/route-editor\/route\.ts/u }),
		).toHaveAttribute("href", `${web}/pull/18/files#route`);
		await expect(section.getElementsByTagName("a")).not.toHaveLength(0);
		const commits = canvas.getAllByRole("link", { name: /^d8be241 /u });
		await expect(commits).toHaveLength(1);
		await expectNoPageOverflow();
	},
});

/** The tool sent a part of the changes and the comments, and does not name each author. */
export const PartialChanges = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		detail: {
			...detail,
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
				...detail.changes,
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
		},
	},
	play: async ({ canvas }) => {
		const section = canvas.getByRole("region", { name: "Files changed" });
		await expect(section).toHaveTextContent(
			/save\(stops\);.*Can we save an empty route.*Unknown account.*1 hour ago.*The editor checks the stop count.*assets/u,
		);
		await expect(section).not.toHaveTextContent("This uses the old editor.");
		const discussion = canvas.getByRole("region", { name: "Discussion" });
		await expect(discussion).toHaveTextContent(
			/Only some comments are available\..*Removed account.*3 hours ago.*This uses the old editor\./u,
		);
		await expect(discussion).not.toHaveTextContent("casey");
		await expect(
			section.querySelector(`a[href="${web}/pull/18/files#legacyL6"]`),
		).toHaveTextContent("6");
		await expect(canvas.getByText("assets/route.svg").closest("a")).toBeNull();
		await expect(canvas.getByText("Some lines are unavailable.")).toBeVisible();
		await expect(canvas.getByText("Only some changes are available.")).toBeVisible();
		await expectNoPageOverflow();
	},
});
