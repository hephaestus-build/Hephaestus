import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { WorkListItem } from "@/integrations/items/work-list-item";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { SourceSummary } from "./SourceSummary";
import { boardPage } from "./work-fixtures";

const project = exampleReference({
	provider: "FIGMA",
	kind: "design.folder",
	id: "riders",
	title: "Rider research",
});
const reference = { ...boardPage.work.item.reference, place: project };
const author = exampleReference({
	provider: "FIGMA",
	kind: "person",
	id: "member-7",
	title: "Mina Park",
});
const listed = {
	id: "7301",
	tool: "figma",
	kind: reference.kind,
	reference,
	labels: [],
	people: [
		{
			role: "author",
			person: { key: "member.7", name: "Mina Park", account: author },
		},
	],
	lastEventAt: minutesBefore(41),
} satisfies WorkListItem;

const meta = preview.meta({
	component: SourceSummary,
	args: {
		reference,
		listed,
		size: "row",
		link: <a href="#work-7301" />,
	},
});

/** A row of a list: the tool's own mark, the name as the one link, then what the list knows. */
export const Default = meta.story({
	args: { aside: "Mentioned in 2 reviews" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Closed stops: what riders need" }),
		).toHaveAttribute("href", "#work-7301");
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
		await expect(canvas.getByText("Rider research")).toBeVisible();
		await expect(canvas.getByText("Mina Park")).toBeVisible();
		await expect(canvas.getByText("41 minutes ago")).toBeVisible();
		await expect(canvas.getByText("Mentioned in 2 reviews")).toBeVisible();
	},
});

/** A list of one place does not repeat the place on each row. */
export const InPlace = meta.story({
	args: { hidePlace: true, hideTime: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/^Active/u)).toBeNull();
		await expect(canvas.queryByText("Rider research")).toBeNull();
	},
});

/** Without the facts of the list, the row says only what the reference says. It claims no author and no time. */
export const ReferenceOnly = meta.story({
	args: { listed: undefined },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Closed stops: what riders need" }),
		).toBeVisible();
		await expect(canvas.queryByText(/ago/u)).toBeNull();
	},
});

/** A row in a narrow column, in the dark theme. */
export const Narrow = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Closed stops: what riders need" }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** In a sentence: the mark and the name on one line, cut when the line is short. */
export const Reference = meta.story({
	args: { size: "reference" },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
		await expect(canvas.queryByText(/ago/u)).toBeNull();
	},
});
