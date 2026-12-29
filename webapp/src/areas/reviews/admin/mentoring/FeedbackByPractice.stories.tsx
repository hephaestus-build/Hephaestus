import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { FeedbackByPractice } from "./FeedbackByPractice";

import { weeks } from "./mentoring-fixtures";

const meta = preview.meta({
	component: FeedbackByPractice,
	parameters: { layout: "padded" },
	args: {
		workspaceSlug: "acme",
		search: { from: "2026-10-12", utcDates: true },
		state: { status: "ready", weeks },
	},
});
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("3 of 5")).toBeVisible();
		const link = canvas.getByRole("link", { name: "7 delivered for Explain the change" });
		await expect(link).toHaveAttribute("href", expect.stringContaining("DELIVERED"));
		await expect(link).toHaveAttribute("href", expect.stringContaining("2026-10-12"));
		await expect(
			canvas.getByRole("link", { name: "3 disagreements for Explain the change" }),
		).toHaveAttribute("href", expect.stringContaining("answer=DISAGREE"));
		await userEvent.click(canvas.getByRole("button", { name: "By week" }));
		await expect(
			canvas.getByRole("link", { name: "4 answered for Explain the change" }),
		).toHaveAttribute("href", expect.stringContaining("answer=ANSWERED"));
		await expect(canvas.getByText("Week of 9 November 2026")).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const Narrow = meta.story({ ...Default.input, globals: { viewport: { value: "reflow" } } });
export const Empty = meta.story({ args: { state: { status: "ready", weeks: [] } } });
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Failed = meta.story({
	args: { state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
});
