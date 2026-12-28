import { expect } from "storybook/test";

import preview from "#.storybook/preview";

import { FeatureFlagDevToolsPanel } from "./FeatureFlagDevTools";

const meta = preview.meta({ component: FeatureFlagDevToolsPanel });

export const Collapsed = meta.story({
	args: {
		flags: { BROWSER_FAULT_REPORTS: false, PAGE_EXPERIENCE_METRICS: false, PAGE_TOOLS: false },
	},
});

export const Mixed = meta.story({
	args: {
		flags: { BROWSER_FAULT_REPORTS: false, PAGE_EXPERIENCE_METRICS: false, PAGE_TOOLS: true },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Flags" }));
		await expect(canvas.getByText("On")).toBeVisible();
		await expect(canvas.getAllByText("Off")).toHaveLength(2);
	},
});
