import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { NOW } from "#screenshot-story";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ReviewFlowChart } from "./ReviewFlowChart";

const meta = preview.meta({
	component: ReviewFlowChart,
	args: {
		asOf: NOW,
		pace: [1, 3, 2, 4, 5, 4].map((arrived, i) => ({
			start: new Date(NOW.getTime() - (6 - i) * 3_600_000),
			arrived,
			finished: arrived - 1,
			open: i + 1,
			failed: 0,
			other: 0,
		})),
		stages: [
			{
				name: "WAITING",
				amount: 6,
				oldest: new Date(NOW.getTime() - 600_000),
				p90: 120,
				delayed: false,
			},
			{ name: "REVIEW", amount: 0, delayed: false },
		],
	},
});
export const QueueGrowing = meta.story({
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("group", { name: "Reviews by hour" })).getAllByRole("button"),
		).toHaveLength(6);
		await expect(canvas.getByText("Waiting")).toBeVisible();
	},
});
export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const InAList = meta.story({
	args: { compact: true, scale: 6 },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: /5 requested/u })).toBeVisible();
	},
});
