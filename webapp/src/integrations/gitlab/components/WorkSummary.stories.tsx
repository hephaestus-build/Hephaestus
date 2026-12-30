import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { WorkItem } from "@/api/types.gen";
import { merge } from "@/integrations/items/token-examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { issueDetail, mergeRequestDetail, nia } from "./work-examples";
import { WorkSummary } from "./WorkSummary";

const request = { ...mergeRequestDetail.work, checks: "FAILURE" } satisfies WorkItem;
const issue = issueDetail.work;

const meta = preview.meta({
	component: WorkSummary,
	args: {
		item: request,
		reference: merge,
		size: "row",
		link: <a href="#work-18" />,
	},
	parameters: { layout: "padded" },
});

/** A merge request in a list: its state, title, project and number, author, pipeline, review and reviewers. */
export const Default = meta.story({
	args: { aside: "Lee Park asked you for a review on Friday" },
	play: async ({ canvas }) => {
		const state = canvas.getByRole("img", { name: "Merge request · Open" });
		const title = canvas.getByRole("link", { name: merge.title });
		await expect(state).toAppearBefore(title);
		await expect(title).toHaveAttribute("href", "#work-18");
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
		await expect(canvas.getByText("atlas/web!18")).toBeVisible();
		await expect(canvas.getByText("1 day ago").parentElement).toHaveTextContent(
			/^created 1 day ago by Sam Lee$/u,
		);
		await expect(canvas.getByText("1 day ago")).toHaveAttribute(
			"title",
			expect.stringMatching(/^\d+ \w+ \d{4}, \d+:\d\d [ap]m$/u),
		);
		await expect(canvas.getByText("Pipeline failed")).toBeVisible();
		await expect(canvas.getByText("Awaiting review")).toBeVisible();
		const reviewers = within(canvas.getByRole("group", { name: "Reviewers" }));
		await expect(reviewers.getByRole("img", { name: "Nia Vale" })).toBeVisible();
		await expect(reviewers.getByRole("img", { name: "Lee Park" })).toBeVisible();
		await expect(canvas.getByText("about 1 hour ago").parentElement).toHaveTextContent(
			/^updated about 1 hour ago$/u,
		);
		await expect(canvas.getByText("Lee Park asked you for a review on Friday")).toBeVisible();
	},
});

/** A list of one project leaves the project out of each row. */
export const InProject = meta.story({
	args: { hidePlace: true, hideTime: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/^updated/u)).toBeNull();
		await expect(canvas.getByText("!18", { exact: true })).toBeVisible();
		await expect(canvas.queryByText(/atlas\/web/u)).toBeNull();
	},
});

/** One line for a sentence or a navigation entry: the state, the title and the number. */
export const Reference = meta.story({
	args: { size: "reference" },
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: /Keep the route after a reload/u });
		await expect(link).toHaveAttribute("href", "#work-18");
		await expect(within(link).getByRole("img", { name: "Merge request · Open" })).toBeVisible();
		await expect(within(link).getByText("!18")).toBeVisible();
		await expect(canvas.queryByText(/Sam Lee|Pipeline|created/u)).toBeNull();
	},
});

export const Issue = meta.story({
	args: { item: issue, reference: issue.reference, link: <a href="#work-42" /> },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Issue · Open" })).toBeVisible();
		await expect(canvas.getByText("atlas/web#42")).toBeVisible();
		await expect(canvas.getByText("1 day ago").parentElement).toHaveTextContent(
			/^created 1 day ago by Sam Lee$/u,
		);
		await expect(canvas.queryByText(/Pipeline|review/u)).toBeNull();
		await expect(canvas.queryByRole("group", { name: "Reviewers" })).toBeNull();
	},
});

export const Draft = meta.story({
	args: { item: { ...request, isDraft: true, checks: "PENDING", reviewDecision: undefined } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Merge request · Draft" })).toBeVisible();
		await expect(canvas.getByText("Pipeline pending")).toBeVisible();
	},
});

/** A merged merge request keeps its pipeline result. Its review is over, so the row leaves it out. */
export const Merged = meta.story({
	args: { item: { ...request, state: "MERGED", checks: "SUCCESS", reviewDecision: "APPROVED" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Merge request · Merged" })).toBeVisible();
		await expect(canvas.getByText("Pipeline passed")).toBeVisible();
		await expect(canvas.queryByText("Approved")).toBeNull();
	},
});

export const Closed = meta.story({
	args: { item: { ...request, state: "CLOSED", checks: "NO_PIPELINE" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Merge request · Closed" })).toBeVisible();
		await expect(canvas.queryByText(/pipeline/iu)).toBeNull();
	},
});

/** The tool sent no name for the author and for one reviewer. The row shows neither, and no login in their place. */
export const NamesOmitted = meta.story({
	args: {
		item: {
			...request,
			author: { ...request.author, reference: { ...request.author.reference, title: undefined } },
			reviewers: [
				{ state: "APPROVED", user: nia },
				{
					state: "REQUESTED",
					user: { id: 60, login: "kit", reference: { availability: "UNAVAILABLE" } },
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 day ago").parentElement).toHaveTextContent(
			/^created 1 day ago$/u,
		);
		await expect(canvas.queryByText(/sam-l|kit|by/u)).toBeNull();
		const reviewers = within(canvas.getByRole("group", { name: "Reviewers" }));
		// Each face is named with its verdict. The reviewer whose account is unavailable has no face.
		await expect(reviewers.getAllByRole("img", { name: /: /u })).toHaveLength(1);
		await expect(reviewers.getByRole("img", { name: /^Nia Vale: /u })).toBeVisible();
	},
});

/** Only the facts that the tool sent: no dates, no author, no pipeline, no review. */
export const TitleOnly = meta.story({
	args: {
		item: { id: 18, type: "PULL_REQUEST", state: "OPEN", isDraft: false, reference: merge },
		link: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(merge.title)).toBeVisible();
		await expect(canvas.getByText("atlas/web!18")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByText(/created|updated|by|Pipeline|review/u)).toBeNull();
	},
});

const longTitle =
	"Restore every stop of a saved route in its original order after the map reloads on a slow connection";

export const LongTitlePhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: { reference: { ...merge, title: longTitle }, aside: "Lee Park asked you for a review" },
	play: async ({ canvas }) => {
		const title = canvas.getByRole("link", { name: longTitle });
		const mark = canvas.getByRole("img", { name: "Merge request · Open" });
		await expect(title).toBeVisible();
		await expect(title.getBoundingClientRect().top).toBeLessThan(
			mark.getBoundingClientRect().bottom,
		);
		await expect(canvas.getByText("Pipeline failed")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const LongReferencePhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { size: "reference", reference: { ...merge, title: longTitle } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Merge request · Open" })).toBeVisible();
		await expect(canvas.getByText("!18")).toBeVisible();
		await expectNoPageOverflow();
	},
});
