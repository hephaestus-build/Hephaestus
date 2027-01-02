import { expect, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";
import { expectWithinViewport } from "@/stories/reflow";

import { SyncErrorTip } from "./SyncErrorTip";

const meta = preview.meta({
	component: SyncErrorTip,
	parameters: { layout: "centered" },
	args: { label: "Error for Engineering Handbook", message: "The Outline API key was revoked." },
});

export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: args.label })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		const panel = await screen.findByRole("dialog", { name: "Sync error" });
		await expectSettledVisible(panel);
		await expect(panel).toHaveTextContent(args.message);
	},
});

export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { message: `Could not sync engineering/${"service-".repeat(12)}api` },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: args.label }));
		const panel = await screen.findByRole("dialog", { name: "Sync error" });
		await expectSettledVisible(panel);
		await expectWithinViewport(panel);
		await expect(panel.scrollWidth).toBeLessThanOrEqual(panel.clientWidth);
	},
});
