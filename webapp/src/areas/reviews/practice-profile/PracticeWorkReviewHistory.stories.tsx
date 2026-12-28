import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { detailResult } from "@/stories/practice-detail-story-mock-data";
import { listedResultOf } from "./observation-filter";
import { PracticeWorkReviewHistory } from "./PracticeWorkReviewHistory";

const result = listedResultOf(detailResult);
const earlier = {
	...result,
	id: "earlier",
	outcome: "NOT_MET" as const,
	recordedAt: new Date("2026-10-08T12:00:00Z"),
};
const later = {
	...result,
	id: "later",
	outcome: "MET" as const,
	recordedAt: new Date("2026-10-10T12:00:00Z"),
};
const meta = preview.meta({
	component: PracticeWorkReviewHistory,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", results: [later, earlier] },
		feedback: [],
		onSelect: fn(),
	},
});

export const RevisionsOnOneRow = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/1 piece of work · 2 reviews shown/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /not met/iu }));
		await expect(args.onSelect).toHaveBeenLastCalledWith("earlier");
		await userEvent.click(canvas.getByRole("button", { name: "Show as table" }));
		await expect(canvas.getByRole("table")).toBeVisible();
	},
});

export const Empty = meta.story({ args: { state: { status: "ready", results: [] } } });
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ReadError = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
});
