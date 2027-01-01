import type { StoryContext } from "@storybook/react-vite";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { EvidenceDiff } from "@/api/types.gen";
import type { ItemParts } from "@/integrations/define-integration";
import { ItemReference } from "@/integrations/items/ItemReference";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { merge } from "@/integrations/items/token-fixtures";
import { itemPageReview } from "@/stories/integrations/item-page-parts";
import { expectNoPageOverflow } from "@/stories/reflow";
import { hoursBefore, minutesBefore } from "@/stories/story-clock";
import {
	headSha,
	issueDetail,
	lee,
	longDetail,
	longPath,
	mapFile,
	mergeRequestDetail,
	milestone,
	nia,
	partialDetail,
	web,
	work,
} from "./work-fixtures";
import { WorkPage, WorkPart, type WorkPageProps } from "./WorkPage";

const finding = {
	kind: "DIFF",
	path: mapFile,
	side: "NEW",
	startLine: 17,
	endLine: 17,
	version: headSha,
	source: merge,
	hunk: "",
	lines: [],
	omissions: [],
} satisfies EvidenceDiff;

/** Stand-ins for the parts that the page frame supplies. Each is the real slot with invented words. */
function parts(reference: ItemParts["reference"], level: 2 | 3 = 2) {
	const Title = `h${level}` as const;
	return {
		reference,
		level,
		density: level === 2 ? "page" : "level",
		asOf: minutesBefore(5),
		open: (
			<ProviderLink href={reference.url} explicit>
				Open in GitLab
			</ProviderLink>
		),
		review: itemPageReview(
			{ reference, level },
			"Check the route after a reload",
			"The route can be out of date after a reload.",
			reference.kind === "gitlab.merge_request" ? { ...finding, source: reference } : undefined,
		),
		links: (
			<section aria-label="Linked work" className="grid gap-2 text-sm">
				<Title className="font-semibold">Linked work</Title>
				<ItemReference
					to={reference.kind === "gitlab.work_item" ? merge : issueDetail.work.reference}
					level="named"
				/>
			</section>
		),
		history: (
			<ol className="grid gap-1 text-sm text-muted-foreground">
				<li>Review started</li>
				<li>Feedback sent</li>
			</ol>
		),
	} satisfies ItemParts;
}

/** The merge request with a project that the reader can open. */
const request = { ...merge, place: { ...merge.place, url: web } };

/** Where the side column stands against the open tab: beside it, or below it. */
async function expectSide(
	canvas: StoryContext<WorkPageProps>["canvas"],
	placed: "beside" | "below",
) {
	const side = canvas.getByRole("complementary").getBoundingClientRect();
	const content = canvas.getByRole("tabpanel").getBoundingClientRect();
	if (placed === "beside") {
		await expect(side.left).toBeGreaterThanOrEqual(content.right);
		await expect(
			canvas.getByRole("region", { name: "Hephaestus review" }).getBoundingClientRect().right,
		).toBeGreaterThan(content.right);
	} else {
		await expect(side.top).toBeGreaterThanOrEqual(content.bottom);
		await expect(side.left).toBe(content.left);
	}
}

const meta = preview.meta({
	component: WorkPage,
	args: { detail: mergeRequestDetail, ...parts(request) },
	parameters: { layout: "padded" },
});

/** A complete merge request: every list is whole, and jobs, tests, changes and threads are at one commit. */
export const Default = meta.story({
	tags: ["page"],
	play: async ({ canvas }) => {
		const title = canvas.getByRole("heading", { level: 1 });
		await expect(title).toHaveTextContent(merge.title);
		const location = canvas.getByRole("list", { name: "Location in GitLab" });
		await expect(location).toHaveTextContent(/^atlasweb.*Merge requests!18$/u);
		await expect(location).toAppearBefore(title);
		await expect(within(location).getByRole("link", { name: /^web/u })).toHaveAttribute(
			"href",
			web,
		);
		const header = within(canvas.getByRole("banner"));
		await expect(header.getByText("Open", { exact: true })).toBeVisible();
		await expect(header.getByText("requested to merge")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /^Open in GitLab/u })).toHaveAttribute(
			"href",
			merge.url,
		);
		await expect(canvas.queryByText(/As of/u)).toBeNull();
		const tabs = within(canvas.getByRole("tablist", { name: "Merge request sections" }));
		await expect(tabs.getAllByRole("tab").map((tab) => tab.textContent)).toEqual([
			"Overview3",
			"Commits2",
			"Pipelines",
			"Changes1",
		]);
		await expect(tabs.getByRole("tab", { name: /^Overview/u })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		const overview = within(canvas.getByRole("tabpanel", { name: /^Overview/u }));
		const plan = overview.getByRole("heading", { name: "Test plan", level: 3 });
		await expect(overview.getByRole("heading", { name: "Description", level: 2 })).toAppearBefore(
			plan,
		);
		const review = canvas.getByRole("heading", { name: "Hephaestus review", level: 2 });
		const activity = overview.getByRole("heading", { name: "Activity", level: 2 });
		await expect(plan).toAppearBefore(overview.getByText("Pipeline running"));
		await expect(review).toAppearBefore(plan);
		await expect(review).toAppearBefore(activity);
		await expect(activity).toAppearBefore(overview.getByRole("heading", { name: "History" }));
		const notes = within(overview.getByRole("region", { name: "Activity" }));
		await expect(notes.getAllByRole("listitem")).toHaveLength(2);
		for (const [name, age] of [
			["Nia Vale", "about 3 hours ago"],
			["Sam Lee", "about 2 hours ago"],
			["Lee Park", "40 minutes ago"],
		] as const) {
			await expect(notes.getByRole("img", { name })).toBeVisible();
			await expect(notes.getByText(age)).toHaveAttribute(
				"title",
				expect.stringMatching(/^\d+ \w+ \d{4}, \d+:\d\d [ap]m$/u),
			);
		}
		await expect(canvas.queryByText(/Only some|incomplete|unavailable|account$/u)).toBeNull();
		const side = within(canvas.getByRole("complementary", { name: "Merge request details" }));
		await expect(side.getByRole("heading", { name: "Assignee", level: 2 })).toAppearBefore(
			side.getByRole("heading", { name: "2 Reviewers", level: 2 }),
		);
		await expect(side.getByRole("button", { name: "Nia Vale · Approved" })).toBeVisible();
		const goal = side.getByRole("heading", { name: "Milestone" });
		await expect(side.getByRole("heading", { name: "Labels" })).toAppearBefore(goal);
		await expect(goal).toAppearBefore(side.getByRole("heading", { name: "Linked work" }));
		await expect(goal.parentElement).toHaveTextContent(/Saved routes.*Due 12 March 2027$/u);
		await expectSide(canvas, "beside");
		await expectNoPageOverflow();
	},
});

/** The arrow keys move through the tabs. The review stays mounted behind another tab. */
export const Keyboard = meta.story({
	play: async ({ canvas, userEvent }) => {
		const overview = canvas.getByRole("tab", { name: /^Overview/u });
		overview.focus();
		await userEvent.keyboard("{ArrowRight}");
		const commits = within(canvas.getByRole("tabpanel", { name: /^Commits/u }));
		await expect(commits.getByRole("list")).toHaveTextContent(
			/Reload the route before the map draws.*Sam Lee.*about 2 hours ago.*a1b2c3d4.*Read the route ID/u,
		);
		await expect(commits.getByRole("link", { name: /^Reload the route before/u })).toHaveAttribute(
			"href",
			`${web}/-/commit/${headSha}`,
		);
		await userEvent.keyboard("{ArrowRight}");
		await expect(canvas.getByRole("tab", { name: "Pipelines" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		const pipelines = within(canvas.getByRole("tabpanel", { name: "Pipelines" }));
		await expect(pipelines.getByRole("list", { name: "test jobs" })).toHaveTextContent(
			/Failed.*map routes.*Running.*map routes/u,
		);
		await expect(pipelines.getByRole("link", { name: /^compile/u })).toHaveAttribute(
			"href",
			expect.stringMatching(/jobs\/817$/u),
		);
		await expect(pipelines.getByText("25 tests")).toBeVisible();
		await expect(pipelines.getByText("87.5% success rate")).toBeVisible();
		await expect(pipelines.getByRole("rowheader", { name: "Route editor" })).toBeVisible();
		await userEvent.keyboard("{ArrowRight}");
		const changes = within(canvas.getByRole("tabpanel", { name: /^Changes/u }));
		await expect(changes.getByRole("link", { name: /load-route\.ts/u })).toHaveAttribute(
			"href",
			expect.stringMatching(/diffs#map$/u),
		);
		await expect(changes.getByText("The route might be out of date.")).toBeVisible();
		await expect(changes.getByText("The route can be out of date after a reload.")).toBeVisible();
		await userEvent.keyboard("{Home}");
		await expect(canvas.getByText("Check the route after a reload")).toBeVisible();
	},
});

// A fragment change would navigate the Storybook runner. Check the real target in the opened tab.
function destination(link: HTMLElement) {
	link.addEventListener("click", (event) => event.preventDefault(), { once: true });
	return link.getAttribute("href")?.slice(1) ?? "";
}

/** A finding in the review opens the Changes tab at its line. */
export const FromReviewToLine = meta.story({
	play: async ({ canvas, userEvent }) => {
		const review = within(canvas.getByRole("region", { name: "Hephaestus review" }));
		const link = review.getByRole("link", { name: /load-route\.ts/u });
		const id = destination(link);
		await userEvent.click(link);
		await expect(canvas.getByRole("tab", { name: /^Changes/u })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		const note = await canvas.findByText("The route can be out of date after a reload.");
		await expect(note).toBeVisible();
		await expect(link.ownerDocument.getElementById(id)).toContainElement(note);
		await expect(canvas.getByText(/return reload\(route\);$/u)).toAppearBefore(note);
	},
});

/** A thread on a line opens the same thread under that line of the diff. */
export const FromThreadToLine = meta.story({
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: "View in changes" });
		const id = destination(link);
		await userEvent.click(link);
		const changes = within(await canvas.findByRole("tabpanel", { name: /^Changes/u }));
		const reply = changes.getByText("I added a reload.");
		await expect(reply).toBeVisible();
		await expect(link.ownerDocument.getElementById(id)).toContainElement(reply);
		await expect(changes.getByText(/return route;$/u)).toAppearBefore(reply);
		await expect(reply).toAppearBefore(changes.getByText(/return reload\(route\);$/u));
		await expect(changes.getByText("Open thread")).toBeVisible();
	},
});

/** The pipeline summary opens the tab with the jobs and the tests. */
export const FromSummaryToJobs = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("list", { name: "Jobs by status" })).toHaveTextContent(
			/1 passed.*1 failed.*1 running/u,
		);
		await userEvent.click(canvas.getByRole("button", { name: "View tests" }));
		await expect(canvas.getByRole("tab", { name: "Pipelines" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(canvas.getByRole("heading", { name: "Tests", level: 2 })).toBeVisible();
	},
});

export const Issue = meta.story({
	tags: ["page"],
	args: { detail: issueDetail, ...parts(issueDetail.work.reference) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent(
			"The map clears after a reload",
		);
		await expect(canvas.getByRole("list", { name: "Location in GitLab" })).toHaveTextContent(
			/Issues#42$/u,
		);
		await expect(canvas.getByText("Issue created")).toBeVisible();
		await expect(canvas.queryByRole("tablist")).toBeNull();
		await expect(canvas.queryByText(/Pipeline|Reviewer/u)).toBeNull();
		await expect(canvas.getByRole("heading", { name: "2 Assignees" })).toBeVisible();
		const notes = within(canvas.getByRole("region", { name: "Activity" }));
		await expect(notes.getByRole("img", { name: "Nia Vale" })).toBeVisible();
		await expect(notes.getByText("about 20 hours ago")).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Hephaestus review" })).toAppearBefore(
			canvas.getByRole("heading", { name: "Activity" }),
		);
	},
});

/** In a drawer level the title is one step lower. Below 1024 px the side column stands below the content. */
export const DrawerLevel = meta.story({
	tags: ["drawer-level"],
	args: parts(request, 3),
	decorators: [
		(Story) => (
			<div className="max-w-[63.5rem]">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { level: 1 })).toBeNull();
		await expect(canvas.getByRole("heading", { level: 2 })).toHaveTextContent(merge.title);
		await expect(canvas.getByRole("heading", { name: "Test plan", level: 4 })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Activity", level: 3 })).toAppearBefore(
			canvas.getByRole("heading", { name: "2 Reviewers", level: 3 }),
		);
		await expectSide(canvas, "below");
	},
});

/** A drawer level of 1080 px has the width for the side column beside the content. */
export const WideDrawerLevel = meta.story({
	tags: ["drawer-level"],
	args: parts(request, 3),
	decorators: [
		(Story) => (
			<div className="max-w-[67.5rem]">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2 })).toHaveTextContent(merge.title);
		await expectSide(canvas, "beside");
		await expectNoPageOverflow();
	},
});

/** The tool sent a part of the jobs, the suites, the comments and the lines. */
export const Partial = meta.story({
	args: { detail: partialDetail },
	play: async ({ canvas, userEvent }) => {
		const notes = canvas.getByRole("region", { name: "Activity" });
		await expect(notes).toHaveTextContent(
			/Only some comments are available\..*Unknown account.*The route might be out of date\..*Removed account/u,
		);
		await expect(canvas.getByRole("tab", { name: "Overview" })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Commits" }));
		await expect(canvas.getByText("Only some commits are available.")).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Pipelines" }));
		await expect(canvas.getByText("The job list is incomplete.")).toBeVisible();
		await expect(canvas.getByText("Only some test suites are available.")).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: /^Changes/u }));
		await expect(canvas.getByText("Only some changes are available.")).toBeVisible();
		await expect(canvas.getByText("Some lines are unavailable.")).toBeVisible();
	},
});

/** Many files, jobs, suites, labels and replies, with long names in each. */
export const Long = meta.story({
	args: { detail: longDetail, partLink: (anchor) => <a href={`#${encodeURIComponent(anchor)}`} /> },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("tab", { name: /^Changes/u })).toHaveTextContent("12");
		const resolved = canvas.getByText("started a thread", { exact: true });
		await expect(canvas.getByText(/Should the empty state link/u)).not.toBeVisible();
		await userEvent.click(resolved);
		await expect(canvas.getByText(/Should the empty state link/u)).toBeVisible();
		await expect(canvas.getByText("Outdated")).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: /^Changes/u }));
		const files = within(canvas.getByRole("navigation", { name: "Changed files" }));
		await expect(files.getAllByRole("link")).toHaveLength(12);
		const file = canvas.getByRole("list", { name: "File changes" }).children[1];
		await expect(files.getByRole("link", { name: longPath })).toHaveAttribute(
			"href",
			`#${file?.id ?? ""}`,
		);
		await expect(file).toHaveAttribute("tabindex", "-1");
		const changes = within(canvas.getByRole("list", { name: "File changes" }));
		await expect(changes.getByRole("link", { name: longPath })).toHaveAttribute(
			"href",
			`#${encodeURIComponent(`file:${longPath}`)}`,
		);
		await expect(changes.getByRole("link", { name: "New line 20" })).toHaveAttribute(
			"href",
			`#${encodeURIComponent(`file:${longPath}:NEW:20`)}`,
		);
		await expect(changes.getByRole("link", { name: "Original line 2" })).toHaveAttribute(
			"href",
			`#${encodeURIComponent("file:src/map/legacy-restore.ts:OLD:2")}`,
		);
		await expectNoPageOverflow();
	},
});

export const LongPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: { detail: longDetail },
	play: async ({ canvas, userEvent }) => {
		await expectNoPageOverflow();
		await userEvent.click(canvas.getByRole("tab", { name: "Commits 140" }));
		await expectNoPageOverflow();
		await userEvent.click(canvas.getByRole("tab", { name: "Pipelines" }));
		await expectNoPageOverflow();
		await userEvent.click(canvas.getByRole("tab", { name: /^Changes/u }));
		await expectNoPageOverflow();
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" }, theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Activity" })).toAppearBefore(
			canvas.getByRole("heading", { name: "2 Reviewers" }),
		);
		await expectSide(canvas, "below");
		await expectNoPageOverflow();
	},
});

export const Tablet = meta.story({
	globals: { viewport: { value: "tablet" } },
	play: async ({ canvas }) => {
		await expectSide(canvas, "below");
		await expectNoPageOverflow();
	},
});

export const Wide = meta.story({
	globals: { viewport: { value: "wide" } },
	play: async ({ canvas }) => {
		await expectSide(canvas, "beside");
		await expectNoPageOverflow();
	},
});

export const Merged = meta.story({
	args: {
		detail: {
			...mergeRequestDetail,
			work: { ...mergeRequestDetail.work, state: "MERGED", reviewDecision: "APPROVED" },
			pipelineStatus: "success",
			merge: {
				mergedAt: minutesBefore(30),
				mergeUser: nia,
				mergeCommitSha: "9f2c7a10b3d4e5f6071829a0b1c2d3e4f5a6b7c8",
				mergeCommitUrl: `${web}/-/commit/9f2c7a10b3d4e5f6071829a0b1c2d3e4f5a6b7c8`,
			},
		},
		revision: "5b91e28c83d2a7c6e3f0b4a81c9d5e7f20a4b6c8",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Merged", { exact: true })).toBeVisible();
		await expect(canvas.getByText("Pipeline passed")).toBeVisible();
		await expect(canvas.getByText("Approved by")).toBeVisible();
		await expect(canvas.getByText("5b91e28c")).toBeVisible();
		const outcome = canvas.getByText("Merged by").parentElement?.parentElement;
		await expect(outcome).toHaveTextContent(
			/Merged by.*Nia Vale.*30 minutes ago.*Changes merged into.*main.*with.*9f2c7a10/u,
		);
	},
});

export const ClosedIssue = meta.story({
	args: {
		detail: {
			...issueDetail,
			work: { ...issueDetail.work, state: "CLOSED" },
			closedAt: hoursBefore(4),
			closedBy: lee,
			milestone: { ...milestone, state: "CLOSED" },
		},
		...parts(issueDetail.work.reference),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Closed by").parentElement).toHaveTextContent(
			/Closed by.*Lee Park.*about 4 hours ago/u,
		);
		await expect(
			canvas.getByRole("heading", { name: "Milestone" }).parentElement,
		).toHaveTextContent(/Saved routes.*Closed$/u);
	},
});

/** The tool reported when the merge request was closed, but not who closed it. */
export const ClosedByNobodyNamed = meta.story({
	args: {
		detail: {
			...mergeRequestDetail,
			work: { ...mergeRequestDetail.work, state: "CLOSED" },
			closedAt: hoursBefore(4),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Pipeline running")).toBeVisible();
		await expect(canvas.queryByText(/Closed by|Changes merged/u)).toBeNull();
		await expect(canvas.getByText("about 4 hours ago")).toBeVisible();
	},
});

export const Draft = meta.story({
	args: {
		detail: {
			work: { ...work, isDraft: true },
			discussions: { partial: false, threads: [] },
			labels: [],
			targetBranch: "main",
		},
		links: undefined,
		history: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Draft", { exact: true })).toBeVisible();
		await expect(canvas.getByText("requested to merge")).toBeVisible();
		await expect(canvas.queryByRole("tablist")).toBeNull();
		await expect(canvas.queryByRole("complementary")).toBeNull();
		await expect(canvas.queryByRole("heading", { name: "Activity" })).toBeNull();
	},
});

/** The reader can see the item but not its content in GitLab. The review still shows. */
export const Unavailable = meta.story({
	args: {
		detail: {
			...mergeRequestDetail,
			work: { ...mergeRequestDetail.work, reference: { availability: "UNAVAILABLE" } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent(merge.title);
		await expect(canvas.getByRole("heading", { name: "Hephaestus review" })).toBeVisible();
		await expect(canvas.queryByText(/Sam Lee|Pipeline|Test plan|Nia Vale/u)).toBeNull();
		await expect(canvas.queryByRole("tablist")).toBeNull();
	},
});

const part = ({ detail, ...rest }: WorkPageProps, anchor: string) => (
	<WorkPart detail={detail} {...rest} anchor={anchor} />
);

/** One file as its own part, with the threads and the findings on its lines. */
export const FilePart = meta.story({
	render: (args) => part(args, `file:${mapFile}`),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /load-route\.ts/u })).toBeVisible();
		await expect(canvas.getByText("I added a reload.")).toBeVisible();
		await expect(canvas.getByText("The route can be out of date after a reload.")).toBeVisible();
		await expect(canvas.queryByRole("heading")).toBeNull();
		await expect(canvas.queryByRole("tablist")).toBeNull();
	},
});

/** One line with the lines around it. */
export const LinePart = meta.story({
	args: { detail: longDetail },
	render: (args) => part(args, `file:${longPath}:NEW:20`),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "New line 20" })).toBeVisible();
		await expect(canvas.getByText(/step19 = await loader\.step\(19\);$/u)).toBeVisible();
		await expect(canvas.getByText(/step11 = await loader\.step\(11\);$/u)).toBeVisible();
		await expect(canvas.queryByText(/step10 = await loader\.step\(10\);$/u)).toBeNull();
		await expect(canvas.queryByText(/step28 = await loader\.step\(28\);$/u)).toBeNull();
	},
});
