import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { HomeFeedbackCard } from "./HomeFeedbackCard";

const onOpen = fn();
const meta = preview.meta({
	component: HomeFeedbackCard,
	args: {
		row: {
			workspace: { name: "Harbour Course", slug: "harbour" },
			feedback: {
				headline: "Name what the test proves",
				id: "test-plan",
				isNew: true,
				open: true,
				practice: "Test the behavior",
				practiceSlug: "tests",
				preparedAt: new Date("2026-12-01T10:00:00Z"),
			},
		},
		showWorkspace: true,
		open: false,
		onOpen,
	},
});

export const Collapsed = meta.story({
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: /Name what the test proves/u });
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(trigger);
		await expect(onOpen).toHaveBeenCalledOnce();
	},
});

export const Opening = meta.story({ args: { open: true, state: { status: "loading" } } });
export const Unavailable = meta.story({
	args: {
		open: true,
		state: { status: "error", error: new Error("Read unavailable"), pending: false, onRetry: fn() },
	},
});
