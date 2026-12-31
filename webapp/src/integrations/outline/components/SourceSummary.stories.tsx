import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { WorkListItem } from "@/integrations/items/work-list-item";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { SourceSummary } from "./SourceSummary";
import { documentPage } from "./work-fixtures";

const { reference } = documentPage.work.item;
const author = exampleReference({
	provider: "OUTLINE",
	kind: "person",
	id: "member-7",
	title: "Lena Ortiz",
});
const listed = {
	id: "7301",
	tool: "outline",
	kind: reference.kind,
	reference,
	labels: [],
	people: [
		{
			role: "author",
			person: { key: "member.7", name: "Lena Ortiz", account: author },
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
			canvas.getByRole("link", { name: "Show a closed stop on a saved route" }),
		).toHaveAttribute("href", "#work-7301");
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
		await expect(canvas.getByText("Field guides")).toBeVisible();
		await expect(canvas.getByText("Lena Ortiz")).toBeVisible();
		await expect(canvas.getByText("41 mins ago")).toBeVisible();
		await expect(canvas.getByText("Mentioned in 2 reviews")).toBeVisible();
	},
});

/** A list of one place does not repeat the place on each row. */
export const InPlace = meta.story({
	args: { hidePlace: true, hideTime: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/^Active/u)).toBeNull();
		await expect(canvas.queryByText("Field guides")).toBeNull();
	},
});

/** Without the facts of the list, the row says only what the reference says. It claims no author and no time. */
export const ReferenceOnly = meta.story({
	args: { listed: undefined },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Show a closed stop on a saved route" }),
		).toBeVisible();
		await expect(canvas.queryByText(/ago/u)).toBeNull();
	},
});

/** A row in a narrow column, in the dark theme. */
export const Narrow = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Show a closed stop on a saved route" }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** In a sentence: the mark and the name on one line, cut when the line is short. */
export const Reference = meta.story({
	args: { size: "reference" },
	render: (args) => (
		<div className="max-w-48">
			<SourceSummary {...args} />
		</div>
	),
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link", { name: "Show a closed stop on a saved route" });
		const title = canvas.getByText("Show a closed stop on a saved route");
		await expect(link.clientHeight).toBeLessThanOrEqual(title.clientHeight + 1);
		await expect(title.scrollWidth).toBeGreaterThan(title.clientWidth);
		await expect(canvas.queryByText(/ago/u)).toBeNull();
	},
});
