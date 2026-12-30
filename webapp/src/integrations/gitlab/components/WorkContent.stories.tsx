import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { merge, sam } from "@/integrations/items/token-examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore, minutesBefore } from "@/stories/story-clock";
import { WorkContent, type WorkContentProps } from "./WorkContent";

const work = {
	id: 18,
	type: "PULL_REQUEST",
	state: "OPEN",
	isDraft: false,
	reference: merge,
	author: {
		id: 7,
		login: "sam-l",
		reference: { ...sam, id: "7", nativeLabel: "sam-l", title: "Sam Lee" },
	},
	createdAt: daysBefore(1),
	updatedAt: hoursBefore(1),
} satisfies WorkContentProps["detail"]["work"];
const discussions = { partial: false, threads: [] };
const detail = {
	discussions,
	work: { ...work, checks: "PENDING", reviewDecision: "REVIEW_REQUIRED" },
	sourceBranch: "routes/restore-on-reload",
	targetBranch: "main",
	pipelineStatus: "running",
	labels: [
		{
			id: 1,
			color: "6941ab",
			reference: exampleReference({
				...merge.origin,
				id: "1",
				kind: "scm.label",
				title: "type::bug",
			}),
		},
		{
			id: 2,
			color: "1f75cb",
			reference: exampleReference({
				...merge.origin,
				id: "2",
				kind: "scm.label",
				title: "group::maps",
			}),
		},
	],
	body: "Reloading a saved route used to open a blank map. The editor now reads the route ID from the address before it loads the stops.\n\n## Test plan\n\n- Reload a saved route with three stops.\n- Open the same address in a new tab and check the stop order.",
} satisfies WorkContentProps["detail"];
const checkRuns = {
	sha: "a1b2c3d4e5f6789012345678901234567890abcd",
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
			url: "https://code.example.org/atlas/web/-/jobs/817",
		},
		{ name: "map routes", group: "test", state: "failed", finished: true },
		{
			name: "map routes",
			group: "test",
			state: "running",
			finished: false,
			startedAt: minutesBefore(2),
		},
	],
};
const testReport = {
	sha: checkRuns.sha,
	total: 25,
	passed: 21,
	failed: 2,
	skipped: 1,
	errors: 1,
	partial: true,
	suites: [{ name: "Route editor", total: 14, passed: 12, failed: 1, skipped: 0, errors: 1 }],
};
const latest = {
	...detail,
	work: {
		...detail.work,
		author: {
			...work.author,
			reference: { ...work.author.reference, url: "https://code.example.org/sam-l" },
		},
	},
	headSha: checkRuns.sha,
	commitUrl: "https://code.example.org/atlas/web/-/commit/a1b2c3d4e5f6789012345678901234567890abcd",
	pipelineUrl: "https://code.example.org/atlas/web/-/pipelines/492",
	additions: 64,
	deletions: 0,
	changedFiles: 3,
	checkRuns,
};
const meta = preview.meta({
	component: WorkContent,
	args: { detail, level: 2 },
	parameters: { layout: "padded" },
});
export const MergeRequest = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Pipeline running")).toBeVisible();
		await expect(canvas.queryByText("Pipeline pending")).toBeNull();
		await expect(canvas.getByText("Awaiting review")).toBeVisible();
		await expect(await canvas.findByRole("heading", { name: "Test plan", level: 3 })).toBeVisible();
	},
});
export const Reviewers = meta.story({
	args: {
		detail: {
			...latest,
			work: {
				...latest.work,
				reviewers: [
					{
						state: "APPROVED",
						user: {
							id: 42,
							login: "nia",
							reference: {
								...sam,
								id: "42",
								title: "Nia Vale",
								url: "https://code.example.org/nia",
							},
						},
					},
					{
						state: "COMMENTED",
						user: { id: 43, login: "lee", reference: { ...sam, id: "43", title: "Lee Park" } },
					},
					{
						state: "CHANGES_REQUESTED",
						user: { id: 44, login: "hidden-reviewer", reference: { availability: "UNAVAILABLE" } },
					},
				],
			},
		},
		afterSummary: <p>Review feedback</p>,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("2 Reviewers")).toBeVisible();
		await expect(canvas.getByRole("img", { name: "Nia Vale" })).toHaveTextContent(/^NV$/u);
		await expect(canvas.getByRole("link", { name: /Nia Vale/u })).toHaveAttribute(
			"href",
			"https://code.example.org/nia",
		);
		await expect(canvas.getByText("Approved")).toBeVisible();
		await expect(canvas.getByText("@lee")).toBeVisible();
		await expect(canvas.getByText("Commented")).toBeVisible();
		await expect(canvas.queryByText(/hidden-reviewer/u)).toBeNull();
		await expect(canvas.queryByText("Changes requested")).toBeNull();
		const feedback = canvas.getByText("Review feedback");
		await expect(canvas.getByText("Commented")).toAppearBefore(feedback);
		await expect(feedback).toAppearBefore(canvas.getByText("Jobs"));
	},
});
export const PipelineJobs = meta.story({
	args: { detail: latest },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Sam Lee" })).toHaveTextContent(/^SL$/u);
		await expect(canvas.getByRole("link", { name: /Sam Lee/u })).toHaveAttribute(
			"href",
			latest.work.author.reference.url,
		);
		await expect(canvas.getByText("3 files")).toBeVisible();
		await expect(canvas.getByText("+64")).toBeVisible();
		await expect(canvas.getByText("−0")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /^Pipeline running/u })).toHaveAttribute(
			"href",
			latest.pipelineUrl,
		);
		await expect(canvas.getByRole("link", { name: /^a1b2c3d4/u })).toHaveAttribute(
			"href",
			latest.commitUrl,
		);
		await expect(canvas.getByRole("link", { name: /^compile/u })).toHaveAttribute(
			"href",
			"https://code.example.org/atlas/web/-/jobs/817",
		);
		await expect(canvas.getByText("3 min")).toBeVisible();
		await expect(canvas.getByText("Failed")).toBeVisible();
		await expect(canvas.getByText("Running")).toBeVisible();
		const tests = within(canvas.getByRole("list", { name: "test jobs" }));
		await expect(tests.getAllByText("map routes")).toHaveLength(2);
		await expect(canvas.getByRole("list", { name: "build jobs" })).toHaveTextContent("compile");
		await expect(canvas.queryByRole("link", { name: /^map routes/u })).toBeNull();
	},
});
export const EarlierJobs = meta.story({
	args: {
		detail: {
			...latest,
			checkRuns: { ...checkRuns, sha: "eff06210e5f6789012345678901234567890abcd" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^a1b2c3d4/u })).toHaveAttribute(
			"href",
			latest.commitUrl,
		);
		await expect(canvas.getByText("eff06210")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /^eff06210/u })).toBeNull();
	},
});
export const IncompleteJobs = meta.story({
	args: {
		detail: {
			...detail,
			changedFiles: 1,
			checkRuns: {
				...checkRuns,
				complete: false,
				runs: [{ name: "deploy", state: "new", finished: false }],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 file")).toBeVisible();
		await expect(canvas.getByText("The job list is incomplete.")).toBeVisible();
		await expect(canvas.getByText("Job status unknown")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /^a1b2c3d4/u })).toBeNull();
	},
});
export const NoJobs = meta.story({
	args: { detail: { work, discussions, labels: [], checkRuns: { ...checkRuns, runs: [] } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No jobs for this commit.")).toBeVisible();
		await expect(canvas.queryByText("Changes")).toBeNull();
	},
});
export const Issue = meta.story({
	args: {
		level: 3,
		detail: {
			work: {
				...work,
				id: 42,
				type: "ISSUE",
				reference: exampleReference({
					...merge.origin,
					kind: "scm.issue",
					id: "42",
					nativeLabel: "#42",
					title: "The map clears after a reload",
				}),
			},
			discussions,
			labels: detail.labels,
			body: "When I reload a saved route, I see an empty map. The address still has the route ID.",
		},
	},
});
export const ChecksOnly = meta.story({
	args: {
		detail: {
			work: { ...work, checks: "NO_PIPELINE" },
			discussions,
			labels: [],
			targetBranch: "main",
		},
		level: 3,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No pipeline")).toBeVisible();
		await expect(canvas.getByText("Target branch")).toBeVisible();
		await expect(canvas.queryByRole("heading")).toBeNull();
	},
});
export const UnknownPipeline = meta.story({
	args: { detail: { work, discussions, labels: [], pipelineStatus: "UNKNOWN" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Pipeline status unknown")).toBeVisible();
	},
});
export const Reflow = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	args: {
		detail: {
			...latest,
			work: { ...latest.work, reviewDecision: "CHANGES_REQUESTED" },
			pipelineStatus: "failed",
			sourceBranch: "routes/restore-every-stop-in-the-original-order-after-the-map-reloads",
		},
		level: 3,
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("heading", { name: "Test plan", level: 4 })).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const Unavailable = meta.story({
	args: {
		detail: { ...latest, work: { ...latest.work, reference: { availability: "UNAVAILABLE" } } },
	},
	play: async ({ canvasElement }) => {
		await expect(canvasElement.textContent).toBe("");
	},
});

export const Changes = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		detail: {
			...latest,
			testReport,
			discussions: {
				partial: false,
				threads: [
					{
						id: "note",
						resolved: false,
						anchor: {
							sha: "2a00c3f98b",
							side: "LEFT",
							line: 17,
							path: "src/map/load-route.ts",
							original: false,
						},
						comments: [
							{
								id: "7",
								author: work.author.reference,
								body: "The route might be out of date.",
								createdAt: hoursBefore(2),
								url: "https://code.example.org/atlas/web/-/merge_requests/18#note_7",
							},
							{ id: "8", body: "I added a reload.", createdAt: hoursBefore(1) },
						],
					},
				],
			},
			changes: {
				baseSha: "5b91e28c83",
				headSha: "2a00c3f98b",
				partial: false,
				files: [
					{
						path: "src/map/load-route.ts",
						status: "modified",
						additions: 1,
						deletions: 1,
						url: "https://code.example.org/atlas/web/-/merge_requests/18/diffs#map",
						partial: false,
						lines: [
							{ oldLine: 17, text: "return route;" },
							{
								newLine: 17,
								text: "return reload(route);",
								url: "https://code.example.org/atlas/web/-/merge_requests/18/diffs#map_0_17",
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
			/-return route;.*Original line 17.*The route might be out of date.*I added a reload.*\+return reload/u,
		);
		await expect(section.querySelector('a[href$="#note_7"]')).toBeVisible();
		await expect(canvas.getByText("Unresolved")).toBeVisible();
		const portraits = canvas.getAllByRole("img", { name: "Sam Lee" });
		await expect(portraits).toHaveLength(2);
		await expect(portraits[1]).toHaveAttribute("data-color", portraits[0]?.dataset.color);
		await expect(canvas.getByText("21 of 25 passed")).toBeVisible();
		await expect(canvas.getByText("2 failed")).toBeVisible();
		await expect(canvas.getByText("1 skipped")).toBeVisible();
		await expect(canvas.getByText("Route editor")).toBeVisible();
		await expect(canvas.getByText("12 of 14 passed")).toBeVisible();
		await expect(canvas.getByText("Only some test suites are available.")).toBeVisible();
		const line = section.querySelector(
			'a[href="https://code.example.org/atlas/web/-/merge_requests/18/diffs#map_0_17"]',
		);
		await expect(line).toHaveTextContent("17");
		if (!line?.firstChild) {
			throw new Error("Missing linked line number");
		}
		const digits = document.createRange();
		digits.selectNodeContents(line.firstChild);
		await expect(digits.getClientRects()).toHaveLength(1);
		await expect(section).toHaveTextContent("+return reload(route);");
		await expect(canvas.getByRole("link", { name: /src\/map\/load-route.ts/u })).toHaveAttribute(
			"href",
			"https://code.example.org/atlas/web/-/merge_requests/18/diffs#map",
		);
		await expect(canvas.getByText("2a00c3f9").closest("a")).toBeNull();
		await expectNoPageOverflow();
	},
});

export const EarlierPipeline = meta.story({
	args: { detail: { ...latest, testReport: { ...testReport, sha: "abcd" } } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Unit test report")).toBeNull();
	},
});
