import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

import { expect } from "storybook/test";

// Inspect the changed files and a discussion about the patch.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({
	render: () => <GuideSample id="GL-224" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 of 2 files viewed")).toBeVisible();
		await expect(canvas.getByText("Open thread")).toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-224" register="compact" />,
});
