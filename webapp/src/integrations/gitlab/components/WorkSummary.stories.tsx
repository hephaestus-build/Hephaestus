import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { merge, sam } from "@/integrations/items/token-examples";
import type { WorkListItem } from "@/integrations/items/work-list-item";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, minutesBefore } from "@/stories/story-clock";
import { WorkSummary } from "./WorkSummary";

const request = {
	id: "change-18",
	tool: "gitlab",
	kind: merge.kind,
	reference: merge,
	state: "opened",
	draft: false,
	labels: [{ name: "area::map" }],
	people: [{ role: "author", person: { key: "member.7", name: "Sam Lee", account: sam } }],
	openedAt: daysBefore(1),
	lastEventAt: minutesBefore(65),
} satisfies WorkListItem;
const issue = {
	...merge,
	id: "42",
	kind: "scm.issue",
	noun: { one: "issue", many: "issues" },
	title: "A saved route loses a stop",
	nativeLabel: "#42",
};
const issueRow = {
	...request,
	id: "issue-42",
	kind: issue.kind,
	reference: issue,
	labels: [],
} satisfies WorkListItem;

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

/** A merge request in a list: its state, title, labels, project and number, why it waits and its author. */
export const Default = meta.story({
	args: { reason: "requests", aside: "Lee Park asked you for a review on Friday" },
	play: async ({ canvas }) => {
		const state = canvas.getByRole("img", { name: "Merge request · Open" });
		const title = canvas.getByRole("link", { name: merge.title });
		await expect(state).toAppearBefore(title);
		await expect(title).toHaveAttribute("href", "#work-18");
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
		await expect(canvas.getByText("atlas/web!18")).toBeVisible();
		await expect(canvas.getByText("map")).toBeVisible();
		await expect(canvas.getByText("Review requested")).toBeVisible();
		await expect(canvas.getByText("1 day ago").parentElement).toHaveTextContent(
			/^created 1 day ago by Sam Lee$/u,
		);
		await expect(canvas.getByText("1 day ago")).toHaveAttribute(
			"title",
			expect.stringMatching(/^\d+ \w+ \d{4}, \d+:\d\d [ap]m$/u),
		);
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
	args: { item: issueRow, reference: issue, link: <a href="#work-42" /> },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Issue · Open" })).toBeVisible();
		await expect(canvas.getByText("atlas/web#42")).toBeVisible();
		await expect(canvas.getByText("1 day ago").parentElement).toHaveTextContent(
			/^created 1 day ago by Sam Lee$/u,
		);
	},
});

export const Draft = meta.story({
	args: { item: { ...request, draft: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Merge request · Draft" })).toBeVisible();
	},
});

export const Merged = meta.story({
	args: { item: { ...request, state: "merged" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Merge request · Merged" })).toBeVisible();
	},
});

export const Closed = meta.story({
	args: { item: { ...request, state: "closed" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Merge request · Closed" })).toBeVisible();
	},
});

/** The tool sent no account for the author. The row names nobody in their place. */
export const NamesOmitted = meta.story({
	args: {
		item: {
			...request,
			people: [
				{
					role: "author",
					person: { key: "member.7", name: "sam-l", account: { ...sam, availability: "HIDDEN" } },
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 day ago").parentElement).toHaveTextContent(
			/^created 1 day ago$/u,
		);
		await expect(canvas.queryByText(/sam-l|by/u)).toBeNull();
	},
});

/** Without a title, the row and its link carry the number. */
export const NoTitle = meta.story({
	args: { reference: { ...merge, title: undefined } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: merge.nativeLabel })).toBeVisible();
	},
});

/** Only the facts that the tool sent: no dates, no author, no label. */
export const TitleOnly = meta.story({
	args: {
		item: {
			id: "change-18",
			tool: "gitlab",
			kind: merge.kind,
			reference: merge,
			state: "opened",
			labels: [],
			people: [],
		},
		link: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(merge.title)).toBeVisible();
		await expect(canvas.getByText("atlas/web!18")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByText(/created|updated|by/u)).toBeNull();
	},
});

const longTitle =
	"Restore every stop of a saved route in its original order after the map reloads on a slow connection";

export const LongTitlePhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		reference: { ...merge, title: longTitle },
		reason: "failed",
		aside: "Lee Park asked you for a review",
	},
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
