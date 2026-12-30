import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { merge, sam } from "@/integrations/items/token-examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore, minutesBefore } from "@/stories/story-clock";
import { WorkContent, WorkSidebar, type WorkContentProps } from "./WorkContent";

const web = "https://code.example.org/atlas/web";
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
const author = person(7, "sam-l", "Sam Lee");
const nia = person(42, "nia", "Nia Vale");
const lee = person(43, "lee", "Lee Park");
const work = {
	id: 18,
	type: "PULL_REQUEST",
	state: "OPEN",
	isDraft: false,
	reference: merge,
	author,
	createdAt: daysBefore(1),
	updatedAt: hoursBefore(1),
} satisfies WorkContentProps["detail"]["work"];
const noThreads = { partial: false, threads: [] };
const bug = {
	id: 1,
	color: "6941ab",
	reference: exampleReference({
		...merge.origin,
		id: "1",
		kind: "scm.label",
		title: "type::bug",
	}),
};
const maps = {
	id: 2,
	color: "1f75cb",
	reference: exampleReference({
		...merge.origin,
		id: "2",
		kind: "scm.label",
		title: "group::maps",
	}),
};
const labels = [bug, maps];
const headSha = "a1b2c3d4e5f6789012345678901234567890abcd";
const checkRuns = {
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
const routeEditorSuite = {
	name: "Route editor",
	total: 14,
	passed: 12,
	failed: 1,
	skipped: 0,
	errors: 1,
};
const testReport = {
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
const mapFile = "src/map/load-route.ts";
const staleRoute = {
	id: "note",
	resolved: false,
	anchor: { sha: headSha, side: "LEFT", line: 17, path: mapFile, original: false },
} as const;
/** Every part is present, and the jobs, the tests, the changes and the threads are at one commit. */
const detail = {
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
} satisfies WorkContentProps["detail"];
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
	<div className="max-w-xs">
		<WorkSidebar detail={shown} level={level} />
	</div>
);

export const MergeRequest = meta.story({
	args: { afterSummary: <p>Review feedback</p> },
	play: async ({ canvas }) => {
		const feedback = canvas.getByText("Review feedback");
		const byline = canvas.getByRole("link", { name: /Sam Lee/u });
		await expect(within(byline).getByRole("img", { name: "Sam Lee" })).toHaveTextContent(/^SL$/u);
		await expect(byline).toAppearBefore(feedback);
		await expect(byline).toHaveAttribute("href", author.reference.url);
		const pipeline = canvas.getByRole("link", { name: /^Pipeline running/u });
		await expect(pipeline).toHaveAttribute("href", detail.pipelineUrl);
		await expect(pipeline).toAppearBefore(feedback);
		await expect(canvas.queryByText("Pipeline pending")).toBeNull();
		await expect(canvas.getByText("Awaiting review")).toAppearBefore(feedback);
		const files = canvas.getByText("1 file");
		await expect(files).toAppearBefore(feedback);
		await expect(files.parentElement).toHaveTextContent(/Changes.*1 file.*\+1.*−1/u);
		await expect(await canvas.findByRole("heading", { name: "Test plan", level: 3 })).toBeVisible();
		await expect(canvas.queryByText("Jobs")).toBeNull();
		await expect(canvas.queryByText("type")).toBeNull();
	},
});
export const Reviewers = meta.story({
	render: sidebar,
	args: { detail },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "2 Reviewers", level: 2 })).toBeVisible();
		await expect(canvas.getByRole("img", { name: "Nia Vale" })).toHaveTextContent(/^NV$/u);
		await expect(canvas.getByRole("link", { name: /Nia Vale/u })).toHaveAttribute(
			"href",
			"https://code.example.org/nia",
		);
		await expect(canvas.getByText("Approved")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /^Lee Park/u })).toBeVisible();
		await expect(canvas.getByText("Commented")).toBeVisible();
		const tags = canvas.getByRole("heading", { name: "Labels" });
		await expect(canvas.getByText("Commented")).toAppearBefore(tags);
		await expect(canvas.getByText("maps")).toBeVisible();
		await expect(tags).toAppearBefore(canvas.getByRole("heading", { name: "Pipeline" }));
	},
});
export const PipelineJobs = meta.story({
	render: sidebar,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^a1b2c3d4/u })).toHaveAttribute(
			"href",
			detail.commitUrl,
		);
		await expect(canvas.queryByText("Latest commit")).toBeNull();
		await expect(canvas.getByRole("link", { name: /^compile/u })).toHaveAttribute(
			"href",
			`${web}/-/jobs/817`,
		);
		await expect(canvas.getByText("3 min")).toBeVisible();
		await expect(canvas.getByText("Failed")).toBeVisible();
		await expect(canvas.getByText("Running")).toBeVisible();
		const tests = within(canvas.getByRole("list", { name: "test jobs" }));
		await expect(tests.getAllByRole("link", { name: /^map routes/u })).toHaveLength(2);
		await expect(canvas.getByRole("list", { name: "build jobs" })).toHaveTextContent("compile");
		const checked = canvas.getByText("1 minute ago");
		await expect(checked).toHaveAttribute("title", expect.stringMatching(/\d:\d\d [ap]m$/u));
		await expect(canvas.getByText("21 of 25 passed")).toBeVisible();
		await expect(canvas.getByText("2 failed")).toBeVisible();
		await expect(canvas.getByText("Route editor")).toBeVisible();
		await expect(canvas.getByText("12 of 14 passed")).toBeVisible();
		await expect(canvas.getByText("9 of 11 passed")).toBeVisible();
		await expect(canvas.queryByText("Only some test suites are available.")).toBeNull();
	},
});
export const EarlierJobs = meta.story({
	render: sidebar,
	args: {
		detail: {
			...detail,
			checkRuns: { ...checkRuns, sha: "eff06210e5f6789012345678901234567890abcd" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Latest commit")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /^a1b2c3d4/u })).toHaveAttribute(
			"href",
			detail.commitUrl,
		);
		await expect(canvas.getByText("eff06210")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /^eff06210/u })).toBeNull();
	},
});
export const IncompleteJobs = meta.story({
	render: sidebar,
	args: {
		level: 3,
		detail: {
			work,
			discussions: noThreads,
			labels: [],
			checkRuns: {
				...checkRuns,
				complete: false,
				runs: [
					{ name: "deploy", state: "new", finished: false },
					{ name: "map routes", group: "test", state: "failed", finished: true },
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Pipeline", level: 3 })).toBeVisible();
		await expect(canvas.getByText("The job list is incomplete.")).toBeVisible();
		await expect(canvas.getByText("Job status unknown")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByRole("heading", { name: /Reviewer/u })).toBeNull();
	},
});
export const NoJobs = meta.story({
	render: sidebar,
	args: {
		detail: { work, discussions: noThreads, labels: [], checkRuns: { ...checkRuns, runs: [] } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No jobs for this commit.")).toBeVisible();
	},
});
export const EarlierPipeline = meta.story({
	render: sidebar,
	args: { detail: { ...detail, testReport: { ...testReport, sha: "abcd" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Jobs")).toBeVisible();
		await expect(canvas.queryByText("Unit test report")).toBeNull();
	},
});
export const PartialTests = meta.story({
	render: sidebar,
	args: {
		detail: {
			...detail,
			testReport: { ...testReport, partial: true, suites: [routeEditorSuite] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Only some test suites are available.")).toBeVisible();
		await expect(canvas.queryByText("Map")).toBeNull();
	},
});
export const HiddenReviewerAndLabel = meta.story({
	render: sidebar,
	args: {
		detail: {
			work: {
				...work,
				reviewers: [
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
			discussions: noThreads,
			labels: [bug, { ...maps, reference: { ...maps.reference, availability: "REMOVED" } }],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Reviewer" })).toBeVisible();
		await expect(canvas.getByText("@lee")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByText(/hidden-reviewer/u)).toBeNull();
		await expect(canvas.queryByText("Changes requested")).toBeNull();
		await expect(canvas.getByText("bug")).toBeVisible();
		await expect(canvas.queryByText("maps")).toBeNull();
		await expect(canvas.queryByRole("heading", { name: "Pipeline" })).toBeNull();
	},
});
export const Issue = meta.story({
	render: stacked,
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
			discussions: noThreads,
			labels,
			checkRuns,
			body: "When I reload a saved route, I see an empty map. The address still has the route ID.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Labels", level: 3 })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Pipeline" })).toBeNull();
	},
});
export const ChecksOnly = meta.story({
	render: stacked,
	args: {
		detail: {
			work: { ...work, checks: "NO_PIPELINE" },
			discussions: noThreads,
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
	args: { detail: { work, discussions: noThreads, labels: [], pipelineStatus: "UNKNOWN" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Pipeline status unknown")).toBeVisible();
		await expect(canvas.queryByText("Changes")).toBeNull();
	},
});
export const Reflow = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	render: stacked,
	args: {
		detail: {
			...detail,
			work: { ...detail.work, reviewDecision: "CHANGES_REQUESTED" },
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
	render: stacked,
	args: {
		detail: { ...detail, work: { ...detail.work, reference: { availability: "UNAVAILABLE" } } },
	},
	play: async ({ canvasElement }) => {
		await expect(canvasElement.textContent).toBe("");
	},
});

export const Changes = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: stacked,
	args: { detail },
	play: async ({ canvas }) => {
		const section = canvas.getByRole("region", { name: "Files changed" });
		await expect(section).toHaveTextContent(
			/-return route;.*Original line 17.*Unresolved.*Nia Vale.*@nia.*about 3 hours ago.*The route might be out of date.*Sam Lee.*@sam-l.*about 2 hours ago.*I added a reload.*\+return reload\(route\);/u,
		);
		await expect(section.querySelector('a[href$="#note_7"]')).toBeVisible();
		const faces = within(section).getAllByRole("img", { name: /^(?:Nia Vale|Sam Lee)$/u });
		await expect(faces).toHaveLength(2);
		const discussion = within(canvas.getByRole("region", { name: "Discussion" }));
		await expect(discussion.getByRole("img", { name: "Lee Park" })).toBeVisible();
		await expect(discussion.getByText("Lee Park")).toBeVisible();
		const time = discussion.getByText("40 minutes ago");
		await expect(time.closest("a")).toHaveAttribute("href", `${web}/-/merge_requests/18#note_9`);
		await expect(time).toHaveAttribute(
			"title",
			expect.stringMatching(/^\d+ \w+ \d{4}, \d+:\d\d [ap]m$/u),
		);
		await expect(canvas.queryByText(/account$/u)).toBeNull();
		await expect(canvas.queryByText("Only some comments are available.")).toBeNull();
		const line = section.querySelector(`a[href="${web}/-/merge_requests/18/diffs#map_0_17"]`);
		await expect(line).toHaveTextContent("17");
		if (!line?.firstChild) {
			throw new Error("Missing linked line number");
		}
		const digits = document.createRange();
		digits.selectNodeContents(line.firstChild);
		await expect(digits.getClientRects()).toHaveLength(1);
		await expect(canvas.getByRole("link", { name: /src\/map\/load-route.ts/u })).toHaveAttribute(
			"href",
			`${web}/-/merge_requests/18/diffs#map`,
		);
		await expect(canvas.getAllByRole("link", { name: /^a1b2c3d4/u })).toHaveLength(2);
		await expect(canvas.getByText("21 of 25 passed")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** The tool sent a part of the comments, on an earlier commit, and does not name each author. */
export const PartialChanges = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		detail: {
			...detail,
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
							{
								id: "10",
								author: { ...sam, id: "45", title: "Kit Li" },
								body: "The reload is quick on a slow connection.",
								createdAt: hoursBefore(1),
							},
						],
					},
				],
			},
			changes: { ...detail.changes, headSha: "2a00c3f98b", partial: true },
		},
	},
	play: async ({ canvas }) => {
		const discussion = canvas.getByRole("region", { name: "Discussion" });
		await expect(discussion).toHaveTextContent(
			/Only some comments are available\..*src\/map\/load-route\.ts · a1b2c3d4.*Unknown account.*about 3 hours ago.*The route might be out of date\..*Removed account.*I added a reload\..*Kit Li.*The reload is quick/u,
		);
		await expect(discussion).not.toHaveTextContent("@");
		await expect(discussion).not.toHaveTextContent("Sam Lee");
		await expect(within(discussion).getByRole("img", { name: "Unknown account" })).toBeVisible();
		await expect(canvas.getByText("Only some changes are available.")).toBeVisible();
		await expect(canvas.getByText("2a00c3f9").closest("a")).toBeNull();
		await expectNoPageOverflow();
	},
});
