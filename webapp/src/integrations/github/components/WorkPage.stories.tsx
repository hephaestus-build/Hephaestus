import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { exampleEvidence, itemPageReview } from "@/stories/integrations/item-page-parts";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import {
	issueDetail as issue,
	mergeCommit,
	mergedBy,
	milestone,
	partialDetail,
	pullRequestDetail as detail,
} from "./work-fixtures";
import { WorkPage, WorkPart, type WorkPageProps } from "./WorkPage";

const { reference } = detail.work;
if (!isAvailableReference(reference)) {
	throw new Error("The example needs a visible pull request.");
}
if (!isAvailableReference(issue.work.reference)) {
	throw new Error("The example needs a visible issue.");
}

const meta = preview.meta({
	component: WorkPage,
	render: (args) => (
		<WorkPage
			{...args}
			review={
				args.detail.work.type === "PULL_REQUEST" && args.detail.changes
					? itemPageReview(
							args,
							"Does the code handle a failed save?",
							"Show what happens if saving fails.",
							exampleEvidence({
								version: `1aa74c3..${args.detail.changes.headSha}`,
								partType: "changed_file",
								partKey: "src/route-editor/route.ts",
								side: "NEW",
								startLine: 24,
								endLine: 24,
							}),
						)
					: undefined
			}
		/>
	),
	args: {
		detail,
		reference,
		level: 2,
		density: "page",
		asOf: minutesBefore(1),

		links: <p>Closes #41</p>,
		history: <p>Casey Park approved these changes</p>,
		open: <a href={reference.url}>Open in GitHub</a>,
		partLink: (anchor) => <a href={`#${anchor}`} />,
	},
	parameters: { layout: "padded" },
});

export const PullRequest = meta.story({
	tags: ["page"],
	play: async ({ canvas, userEvent }) => {
		const title = canvas.getByRole("heading", { level: 1 });
		await expect(title).toHaveTextContent("Save the last stop #18");
		await expect(canvas.getByText("atlas/web")).toAppearBefore(title);
		await expect(title).toAppearBefore(canvas.getByText("Open"));
		await expect(canvas.getByText("Open").parentElement?.parentElement).toHaveTextContent(
			/Open.*ari-r.* wants to merge 2 commits into main from fix\/save-last-stop/u,
		);
		const views = within(canvas.getByRole("tablist", { name: "Pull request views" }));
		await expect(views.getByRole("tab", { name: /^Conversation/u })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(views.getByRole("tab", { name: "Checks 2" })).toBeVisible();
		await expect(views.getByRole("tab", { name: "Files changed 3" })).toBeVisible();

		const description = await canvas.findByRole("heading", { name: "How to check", level: 3 });
		const feedback = canvas.getByRole("region", { name: "Hephaestus review" });
		const comment = canvas.getByText(/^I tried this with a saved route/u);
		const history = canvas.getByText("Casey Park approved these changes");
		await expect(feedback).toAppearBefore(description);
		await expect(feedback).toAppearBefore(comment);
		await expect(comment).toAppearBefore(history);
		await expect(history).toAppearBefore(canvas.getByText("Changes approved"));
		await expect(canvas.getByText("Changes approved")).toAppearBefore(
			canvas.getByRole("heading", { name: "Reviewers", level: 2 }),
		);
		await expect(canvas.getByText("No conflicts with base branch")).toBeVisible();
		const goal = canvas.getByRole("heading", { name: "Milestone" });
		await expect(canvas.getByRole("heading", { name: "Assignees" })).toAppearBefore(
			canvas.getByRole("heading", { name: "Labels" }),
		);
		await expect(goal.parentElement).toHaveTextContent(/Route editor 2.*Due by 12 March 2027$/u);
		await expect(canvas.getByRole("img", { name: "ari-r, casey" })).toBeVisible();
		await expect(canvas.getByText("Closes #41")).toBeVisible();

		await userEvent.click(views.getByRole("tab", { name: "Commits 2" }));
		await expect(canvas.getByRole("list", { name: "Commits" })).toHaveTextContent(
			/Test the last stop.*ari-r.*authored.*31c0de9.*Save every stop of the route.*3 hours ago.*d8be241/u,
		);

		await userEvent.click(views.getByRole("tab", { name: "Checks 2" }));
		await expect(canvas.getByRole("link", { name: /Route tests/u })).toBeVisible();
		await expect(feedback).not.toBeVisible();
		await expect(feedback).toBeInTheDocument();

		await userEvent.click(views.getByRole("tab", { name: "Files changed 3" }));
		const files = canvas.getByRole("tabpanel", { name: /^Files changed/u });
		await expect(files).toHaveTextContent(
			/src.*route-editor.*route\.ts.*route\.test\.ts.*trim-stops\.ts.*save\(stops\);.*Can we save an empty route/u,
		);
		await expect(within(files).getByText("Unresolved")).toBeVisible();
		await expect(
			within(files).getByRole("link", { name: "src/route-editor/route.ts" }),
		).toHaveAttribute("href", "#file:src/route-editor/route.ts");
		await expect(within(files).getByRole("link", { name: "Original line 24" })).toHaveAttribute(
			"href",
			"#file:src/route-editor/route.ts:OLD:24",
		);
		await expect(within(files).getByRole("link", { name: "New line 24" })).toHaveAttribute(
			"href",
			"#file:src/route-editor/route.ts:NEW:24",
		);
	},
});

/** A finding in the review opens the files before the page scrolls to its line. */
export const EvidenceJump = meta.story({
	play: async ({ canvas, canvasElement, userEvent }) => {
		const jump = await canvas.findByRole("link", { name: /route\.ts:24/u });
		jump.addEventListener("click", (event) => event.preventDefault(), { once: true });
		await userEvent.click(jump);
		await expect(canvas.getByRole("tab", { name: "Files changed 3" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		const files = canvas.getByRole("tabpanel", { name: /^Files changed/u });
		await expect(files).toBeVisible();
		await expect(files).toHaveTextContent("save(stops);");
		const note = await within(files).findByText("Show what happens if saving fails.");
		await expect(
			canvasElement.ownerDocument.getElementById(jump.getAttribute("href")?.slice(1) ?? ""),
		).toContainElement(note);
	},
});

export const Drawer = meta.story({
	args: { level: 3, density: "level", open: undefined },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: /Save the last stop/u }),
		).toBeVisible();
		await expect(canvas.queryByRole("heading", { level: 1 })).toBeNull();
		await expect(canvas.getByRole("heading", { name: "Reviewers", level: 3 })).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** A panel beside the page is wide enough for the side column, whatever its density. */
export const Panel = meta.story({
	args: { level: 3, density: "level", open: undefined },
	globals: { viewport: { value: "desktop" } },
	decorators: [
		(Story) => (
			<div className="w-[1080px]">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		const description = await canvas.findByRole("heading", { name: "How to check" });
		const reviewers = canvas.getByRole("heading", { name: "Reviewers", level: 3 });
		await expect(reviewers.getBoundingClientRect().left).toBeGreaterThan(
			description.getBoundingClientRect().right,
		);
		await expect(reviewers.getBoundingClientRect().top).toBeGreaterThan(
			canvas.getByRole("region", { name: "Hephaestus review" }).getBoundingClientRect().bottom,
		);
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const Draft = meta.story({
	args: {
		detail: {
			...detail,
			work: { ...detail.work, isDraft: true, reviewDecision: "REVIEW_REQUIRED", checks: "PENDING" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Draft")).toBeVisible();
		await expect(canvas.getByText("Review required")).toBeVisible();
		await expect(canvas.getByText("Some checks haven’t completed yet")).toBeVisible();
	},
});

const merged = {
	...detail,
	work: { ...detail.work, state: "MERGED" },
} satisfies WorkPageProps["detail"];

export const Merged = meta.story({
	args: {
		detail: {
			...merged,
			merge: {
				mergedAt: mergeCommit.authoredAt,
				mergedBy,
				mergeCommitSha: mergeCommit.sha,
				mergeCommitUrl: mergeCommit.url,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Merged").parentElement?.parentElement).toHaveTextContent(
			/casey.* merged 2 commits into main from fix\/save-last-stop.*1 hour ago/u,
		);
		await expect(
			canvas.getByRole("button", { name: "Copy merge commit hash" }).parentElement,
		).toHaveTextContent(/Merge commit.*7c31f0a/u);
		await expect(canvas.queryByText("Changes approved")).toBeNull();
		await expect(canvas.queryByText("No conflicts with base branch")).toBeNull();
	},
});

/** The tool did not report who merged. The author keeps the sentence. */
export const MergedByNobodyNamed = meta.story({
	args: { detail: { ...merged, merge: undefined } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Merged").parentElement?.parentElement).toHaveTextContent(
			/ari-r.* opened this pull request, which was merged into main from/u,
		);
		await expect(canvas.queryByRole("button", { name: "Copy merge commit hash" })).toBeNull();
	},
});

/** The tool reported when the pull request was closed, but not who closed it. */
export const ClosedByNobodyNamed = meta.story({
	args: {
		detail: {
			...detail,
			work: { ...detail.work, state: "CLOSED" },
			closedAt: minutesBefore(20),
			merge: {},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/wanted to merge 2 commits/u)).toBeVisible();
		await expect(canvas.getByText(/20 minutes ago/u).parentElement).toHaveTextContent(/^Closed/u);
		await expect(canvas.queryByText("Changes approved")).toBeNull();
	},
});

export const Conflicts = meta.story({
	args: { detail: { ...detail, merge: { mergeable: false, mergeStateStatus: "DIRTY" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This branch has conflicts that must be resolved")).toBeVisible();
	},
});

/** The tool sent a part of the comments and the changes, and does not name each author. */
export const PartialData = meta.story({
	args: {
		detail: {
			...partialDetail,
			work: { ...detail.work, author: undefined, reviewers: undefined, requestedTeams: undefined },
			labels: [],
			body: undefined,
		},
		links: undefined,
		history: undefined,
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("No description provided.")).toBeVisible();
		await expect(canvas.getAllByText("Unknown account").length).toBeGreaterThan(0);
		await expect(canvas.getByText("Only some comments are available.")).toBeVisible();
		await expect(canvas.getByText("Removed account")).toBeVisible();
		await expect(canvas.getByText("Outdated")).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Reviewers" })).toBeNull();
		await expect(canvas.queryByRole("heading", { name: "Labels" })).toBeNull();
		await expect(canvas.getByRole("tab", { name: "Checks" })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Commits" }));
		await expect(canvas.getByText("Only some commits are available.")).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Files changed 3" }));
		await expect(canvas.getByText("Only some changes are available.")).toBeVisible();
	},
});

export const IssuePage = meta.story({
	name: "Issue",
	tags: ["page"],
	args: { detail: issue, reference: issue.work.reference, links: undefined, history: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toBeVisible();
		await expect(canvas.queryByRole("tablist")).toBeNull();
		await expect(canvas.getByText(/opened this issue/u)).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Labels", level: 2 })).toBeVisible();
	},
});

export const ClosedIssue = meta.story({
	args: {
		detail: {
			...issue,
			work: { ...issue.work, state: "CLOSED" },
			closedAt: minutesBefore(20),
			closedBy: mergedBy,
			milestone: { ...milestone, state: "CLOSED" },
		},
		reference: issue.work.reference,
		links: undefined,
		history: undefined,
	},
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("banner")).getByText("Closed", { exact: true }),
		).toBeVisible();
		await expect(canvas.getByText(/opened this issue/u)).toBeVisible();
		await expect(canvas.getByText(/closed this/u)).toHaveTextContent(
			/casey.*closed this.*20 minutes ago/u,
		);
		await expect(
			canvas.getByRole("heading", { name: "Milestone" }).parentElement,
		).toHaveTextContent(/Route editor 2.*Closed$/u);
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const target = canvas.getByText("main");
		const source = canvas.getByText("fix/save-last-stop");
		await expect(source.getBoundingClientRect().top).toBe(target.getBoundingClientRect().top);
		await expectNoPageOverflow();
		await userEvent.click(canvas.getByRole("tab", { name: "Commits 2" }));
		const hash = canvas.getByText("31c0de9").getBoundingClientRect();
		const copy = canvas.getByRole("button", { name: "Copy commit hash 31c0de9" });
		await expect(copy.getBoundingClientRect().top).toBeLessThan(hash.bottom);
		await expectNoPageOverflow();
	},
});

/** A long branch takes a line of its own. The name of the other branch stays whole. */
export const LongBranchOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		detail: { ...detail, sourceBranch: "fix/save-the-last-stop-when-the-rider-closes-the-map" },
	},
	play: async ({ canvas }) => {
		const target = canvas.getByText("main");
		await expect(target.scrollWidth).toBeLessThanOrEqual(target.clientWidth);
		await expectNoPageOverflow();
	},
});

type PartArgs = Pick<WorkPageProps, "detail"> & { anchor: string };
const part = ({ detail: shown, anchor }: PartArgs) => <WorkPart detail={shown} anchor={anchor} />;

export const FilePart = meta.story({
	render: (args) => part({ detail: args.detail, anchor: "file:src/route-editor/route.ts" }),
	play: async ({ canvas, canvasElement }) => {
		await expect(canvasElement).toHaveTextContent("save(stops);");
		canvas.getByText("Can we save an empty route?");
		await expect(canvas.getByRole("link", { name: /^24/u })).toHaveAttribute(
			"href",
			"https://git.example.org/atlas/web/pull/18/files#routeR24",
		);
		await expect(canvas.queryByRole("heading")).toBeNull();
	},
});
export const LinePart = meta.story({
	render: (args) =>
		part({ detail: args.detail, anchor: "file:src/route-editor/route.test.ts:NEW:3" }),
	play: async ({ canvas, canvasElement }) => {
		await expect(canvasElement).toHaveTextContent("expect(saved().stops).toHaveLength(2);");
		await expect(canvas.getByText("Does this cover a route with a return trip?")).toBeVisible();
	},
});
export const MissingPart = meta.story({
	render: (args) => part({ detail: args.detail, anchor: "file:src/none.ts:NEW:3" }),
	play: async ({ canvasElement }) => {
		await expect(canvasElement.textContent).toBe("");
	},
});
