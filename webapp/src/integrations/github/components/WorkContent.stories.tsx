import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { openPull } from "@/integrations/items/token-examples";
import { issue } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore, minutesBefore } from "@/stories/story-clock";
import { WorkContent, type WorkContentProps } from "./WorkContent";

const author = {
	id: 51,
	login: "ari-r",
	reference: exampleReference({
		...openPull.origin,
		id: "51",
		kind: "person",
		title: "Ari Rowan",
		nativeLabel: "ari-r",
		url: "https://code.example.org/ari-r",
	}),
};
const labels = [
	{
		id: 1,
		color: "d73a4a",
		reference: exampleReference({ ...openPull.origin, kind: "scm.label", id: "1", title: "bug" }),
	},
	{
		id: 2,
		color: "b8e3ff",
		reference: exampleReference({
			...openPull.origin,
			kind: "scm.label",
			id: "2",
			title: "route editor",
		}),
	},
];
const discussions = { partial: false, threads: [] };
const detail = {
	discussions,
	work: {
		id: 18,
		type: "PULL_REQUEST",
		state: "OPEN",
		isDraft: false,
		reference: openPull,
		author,
		createdAt: daysBefore(2),
		updatedAt: hoursBefore(3),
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
		reviewers: [
			{
				state: "APPROVED",
				user: {
					id: 52,
					login: "casey",
					reference: exampleReference({
						...openPull.origin,
						kind: "person",
						title: "Casey Park",
						nativeLabel: "casey",
						id: "52",
						url: "https://code.example.org/casey",
					}),
				},
			},
			{
				state: "COMMENTED",
				user: { id: 53, login: "private", reference: { availability: "UNAVAILABLE" } },
			},
		],
	},
	headSha: "d8be241",
	commitUrl: "https://code.example.org/routes/commit/d8be241",
	changedFiles: 3,
	additions: 14,
	deletions: 0,
	checkRuns: {
		sha: "d8be241",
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
				url: "https://code.example.org/routes/runs/312",
			},
			{ name: "Lint", state: "success", finished: true },
		],
	},
	sourceBranch: "fix/save-last-stop",
	targetBranch: "main",
	labels,
	body: "The route editor dropped the last stop when you saved a route without a return trip. It now saves every stop in the order you added it.\n\n## How to check\n\n1. Add two stops and select **Save route**.\n2. Reload the page. Both stops should still be on the map.",
} satisfies WorkContentProps["detail"];

const meta = preview.meta({
	component: WorkContent,
	args: { detail, level: 2 },
	parameters: { layout: "padded" },
});
export const PullRequest = meta.story({
	args: { afterSummary: <h2>Practice feedback</h2> },
	play: async ({ canvas }) => {
		const feedback = canvas.getByRole("heading", { name: "Practice feedback" });
		await expect(canvas.getByText("Route tests")).toAppearBefore(feedback);
		await expect(feedback).toAppearBefore(canvas.getByRole("heading", { name: "Description" }));
		await expect(canvas.getByText("2 successful checks")).toBeVisible();
		await expect(canvas.getByText("ari-r")).toBeVisible();
		await expect(canvas.getByText("All checks have passed")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Copy checked commit hash" })).toBeVisible();
		await expect(canvas.getByText("Changes approved")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Casey Park/u })).toHaveAttribute(
			"href",
			"https://code.example.org/casey",
		);
		await expect(canvas.getByText("Transit")).toBeVisible();
		await expect(canvas.getByText("3 files changed")).toBeVisible();
		await expect(canvas.getByText("−0")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Route tests/u })).toHaveAttribute(
			"href",
			"https://code.example.org/routes/runs/312",
		);
		await expect(canvas.getByRole("link", { name: /d8be241/u })).toHaveAttribute(
			"href",
			detail.commitUrl,
		);
		await expect(canvas.getByText("Successful in 2 min")).toBeVisible();
		await expect(canvas.getByTitle("Approved")).toBeVisible();
		await expect(canvas.queryByText("private")).toBeNull();
		await expect(canvas.getByText("Ari Rowan").closest("[data-agent-hidden]")).not.toBeNull();
		await expect(
			await canvas.findByRole("heading", { name: "How to check", level: 3 }),
		).toBeVisible();
	},
});
export const PartialChecks = meta.story({
	args: {
		detail: {
			...detail,
			work: { ...detail.work, checks: undefined },
			commitUrl: undefined,
			changedFiles: undefined,
			additions: undefined,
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
		await expect(canvas.getByText("Some checks may be missing.")).toBeVisible();
		await expect(canvas.getByText("1 pending check")).toBeVisible();
		await expect(canvas.getByText("In progress")).toBeVisible();
		await expect(canvas.getByText("State unknown")).toBeVisible();
		await expect(canvas.getByText("Lint").closest("a")).toBeNull();
		await expect(canvas.getByText("d8be241").closest("a")).toBeNull();
		await expect(canvas.getByText("−0")).toBeVisible();
		await expect(canvas.queryByText("+0")).toBeNull();
	},
});
export const Issue = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(detail.sourceBranch)).toBeNull();
		await expect(canvas.queryByText(detail.targetBranch)).toBeNull();
	},
	args: {
		detail: {
			work: {
				id: 41,
				reference: issue,
				type: "ISSUE",
				state: "OPEN",
				isDraft: false,
				author,
				createdAt: hoursBefore(2),
			},
			discussions,
			labels,
			sourceBranch: detail.sourceBranch,
			targetBranch: detail.targetBranch,
			body: "After I save a route and reload the page, the last stop disappears. I can reproduce this with two stops.",
		},
		level: 3,
	},
});
export const Reflow = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	args: {
		detail: {
			...detail,
			checkRuns: {
				...detail.checkRuns,
				sha: "d8be241fd1b37e592f8b1b79782be0f2c4662879",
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
		await expect(
			canvas.getByText("d8be241fd1b37e592f8b1b79782be0f2c4662879").closest("a"),
		).toBeNull();
		await expect(canvas.getByRole("link", { name: /d8be241/u })).toHaveAttribute(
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
			discussions,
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
	args: {
		detail: {
			...detail,
			deletions: 1,
			discussions: {
				partial: true,
				threads: [
					{
						id: "1",
						anchor: {
							sha: detail.headSha,
							side: "RIGHT",
							path: "src/route-editor/route.ts",
							startLine: 23,
							line: 24,
							original: false,
						},
						resolved: true,
						comments: [
							{
								id: "11",
								createdAt: hoursBefore(2),
								author: author.reference,
								body: "Can we save an empty route?",
								url: "https://git.example.org/atlas/web/pull/18#discussion_r11",
							},
							{ id: "12", createdAt: hoursBefore(1), body: "The editor checks the stop count." },
						],
					},
					{
						id: "2",
						anchor: {
							sha: "1367e92",
							side: "RIGHT",
							path: "src/route-editor/route.ts",
							line: 24,
							original: false,
						},
						comments: [{ id: "15", createdAt: hoursBefore(3), body: "This uses the old editor." }],
					},
				],
			},
			changes: {
				baseSha: "26f5611c31",
				headSha: detail.headSha,
				partial: true,
				files: [
					{
						path: "src/route-editor/route.ts",
						status: "modified",
						additions: 1,
						deletions: 0,
						url: "https://git.example.org/atlas/web/pull/18/files#route",
						partial: false,
						lines: [
							{ oldLine: 23, newLine: 23, text: "const stops = route.stops;" },
							{
								newLine: 24,
								text: "save(stops);",
								url: "https://git.example.org/atlas/web/pull/18/files#routeR24",
							},
						],
					},
					{ path: "assets/route.svg", status: "added", partial: true, lines: [] },
					{
						path: "src/legacy.ts",
						status: "removed",
						partial: false,
						lines: [
							{
								oldLine: 6,
								text: "save(previous);",
								url: "https://git.example.org/atlas/web/pull/18/files#legacyL6",
							},
						],
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		const section = canvas.getByRole("region", { name: "Files changed" });
		await expect(section).toHaveTextContent(
			/save\(stops\);.*New lines 23–24.*Resolved.*Can we save an empty route.*The editor checks the stop count.*assets/u,
		);
		await expect(section.querySelector('a[href$="#discussion_r11"]')).toBeVisible();
		await expect(section).not.toHaveTextContent("This uses the old editor.");
		const discussion = canvas.getByRole("region", { name: "Discussion" });
		await expect(discussion).toHaveTextContent("This uses the old editor.");
		await expect(discussion).toHaveTextContent("Only some comments are available.");
		const line = section.querySelector(
			'a[href="https://git.example.org/atlas/web/pull/18/files#routeR24"]',
		);
		await expect(line).toHaveTextContent("24");
		if (!line?.firstChild) {
			throw new Error("Missing linked line number");
		}
		const digits = document.createRange();
		digits.selectNodeContents(line.firstChild);
		await expect(digits.getClientRects()).toHaveLength(1);
		await expect(
			section.querySelector('a[href="https://git.example.org/atlas/web/pull/18/files#legacyL6"]'),
		).toHaveTextContent("6");
		await expect(
			canvas.getByRole("link", { name: /src\/route-editor\/route.ts/u }),
		).toHaveAttribute("href", "https://git.example.org/atlas/web/pull/18/files#route");
		await expect(canvas.getByText("assets/route.svg").closest("a")).toBeNull();
		await expect(canvas.getByText("Some lines are unavailable.")).toBeVisible();
		await expect(canvas.getByText("Only some changes are available.")).toBeVisible();
		await expectNoPageOverflow();
	},
});
