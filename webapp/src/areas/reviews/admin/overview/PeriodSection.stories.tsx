import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { REVIEW_RANGE_OPTIONS } from "@/areas/reviews/admin/practice-reviews/review-range";
import { withStandardPage } from "@/stories/decorators";
import { PeriodSection } from "./PeriodSection";

const meta = preview.meta({
	component: PeriodSection,
	decorators: [withStandardPage],
	args: {
		range: "30d",
		onRangeChange: fn(),
		title: "Activity",
		options: REVIEW_RANGE_OPTIONS,
		children: () => null,
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });
const retry = fn();
export const ReadError = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: retry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
