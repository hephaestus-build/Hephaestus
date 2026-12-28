import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { callNames, reviewCalls } from "./review-call-fixtures";
import { ReviewCalls } from "./ReviewCalls";

const meta = preview.meta({
	component: ReviewCalls,
	tags: ["autodocs"],
	args: { names: callNames, state: { status: "ready", calls: reviewCalls } },
});
export const Running = meta.story({});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Empty = meta.story({ args: { state: { status: "ready", calls: [] } } });
export const ErrorState = meta.story({
	name: "Error",
	args: { state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});
export const Retrying = meta.story({
	args: { state: { status: "error", error: { status: 500 }, pending: true, onRetry: fn() } },
});
