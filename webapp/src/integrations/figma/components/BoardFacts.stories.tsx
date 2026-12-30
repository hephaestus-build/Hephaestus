import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { boardDetail } from "./work-example";
import { BoardFacts } from "./WorkContent";

const meta = preview.meta({
	component: BoardFacts,
	args: { detail: boardDetail },
	render: (args) => (
		<div className="max-w-64">
			<BoardFacts {...args} />
		</div>
	),
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const facts = within(canvas.getByLabelText("Board details"));
		await expect(facts.getAllByText("Mina Park")).toHaveLength(2);
		await expect(facts.getByText("about 5 hours ago")).toHaveAttribute(
			"datetime",
			boardDetail.submittedAt?.toISOString(),
		);
		await expect(facts.getByText("What riders told us")).toBeVisible();
		await expect(facts.getByText("7 sticky notes · 2 other items")).toBeVisible();
		await expect(facts.getByText("Eli West")).toBeVisible();
	},
});

/** A removed account gives no name. The time of the submission stays. */
export const RemovedSubmitter = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		detail: {
			submittedAt: boardDetail.submittedAt,
			submittedBy: boardDetail.submittedBy && {
				...boardDetail.submittedBy,
				availability: "REMOVED",
			},
			sections: [],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Mina Park")).toBeNull();
		await expect(canvas.queryByText("Submitted by")).toBeNull();
		await expect(canvas.getByRole("time")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Nothing = meta.story({
	args: { detail: { sections: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByLabelText("Board details")).toBeNull();
	},
});
