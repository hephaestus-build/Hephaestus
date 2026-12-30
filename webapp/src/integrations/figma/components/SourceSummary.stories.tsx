import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { SourceActivity } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { SourceSummary } from "./SourceSummary";
import { boardDetail, boardWork } from "./work-example";

const project = exampleReference({
	provider: "FIGMA",
	kind: "design.folder",
	id: "riders",
	title: "Rider research",
});
const reference = { ...boardWork.item.reference, place: project };
const activity = {
	itemId: "7301",
	reference,
	actions: [],
	occurrences: [
		{ kind: "CREATED", occurredAt: minutesBefore(190) },
		{ kind: "UPDATED", occurredAt: minutesBefore(41) },
	],
	omitted: 0,
	hasLinkedWork: false,
	author: boardDetail.submittedBy,
	stickyCount: 7,
} satisfies SourceActivity;

const meta = preview.meta({
	component: SourceSummary,
	args: {
		reference,
		activity,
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
		await expect(canvas.getByText("7 sticky notes")).toBeVisible();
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

/** Without activity, the row says only what the reference says. It claims no count and no time. */
export const ReferenceOnly = meta.story({
	args: { activity: undefined },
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
