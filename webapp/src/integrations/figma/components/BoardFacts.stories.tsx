import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore } from "@/stories/story-clock";
import { boardPage } from "./work-fixtures";
import { BoardFacts } from "./WorkContent";

const { board } = boardPage;
const meta = preview.meta({
	component: BoardFacts,
	args: { board },
	render: (args) => (
		<div className="max-w-64">
			<BoardFacts {...args} />
		</div>
	),
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const facts = within(canvas.getByLabelText("Board details"));
		await expect(facts.getByText("A whole page")).toBeVisible();
		await expect(facts.getByText("What riders told us")).toBeVisible();
		await expect(facts.getByText("7 sticky notes · 2 shapes and texts")).toBeVisible();
		await expect(facts.getByText("Eli West")).toBeVisible();
		await expect(facts.getByRole("time")).toHaveAttribute(
			"datetime",
			board.expiresAt.toISOString(),
		);
		await expect(facts.queryByText("Not sent")).toBeNull();
		await expect(facts.queryByText("Your submissions")).toBeNull();
	},
});

/** Part of a page, submitted three times, with things that the plugin did not send. */
export const PartOfPage = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		board: {
			...board,
			extent: "PART_OF_PAGE",
			submissions: [
				{ revision: "3", submittedAt: hoursBefore(5) },
				{ revision: "2", submittedAt: daysBefore(3) },
				{ revision: "1", submittedAt: daysBefore(9) },
			],
			leftOut: [
				{ reason: "EXCLUDED", count: 2 },
				{ reason: "IMAGE", count: 1 },
				{ reason: "NOT_PLACED", count: 1 },
				{ reason: "A_REASON_OF_A_LATER_PLUGIN", count: 4 },
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Part of a page")).toBeVisible();
		await expect(canvas.getByText("2 items that you left out")).toBeVisible();
		await expect(canvas.getByText("1 image")).toBeVisible();
		await expect(canvas.getByText("4 items that Hephaestus cannot read")).toBeVisible();
		await expect(canvas.getByText("1 note on a table")).toBeVisible();
		await expect(canvas.getByText("9 days ago")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** A submission without words still says what it is and how long it stays. */
export const NoWords = meta.story({
	args: { board: { ...board, nodes: [], leftOut: [{ reason: "DRAWING", count: 6 }] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("6 drawings")).toBeVisible();
		await expect(canvas.queryByText("On the board")).toBeNull();
	},
});
