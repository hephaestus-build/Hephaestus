import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { WorkspaceIntegrationErasing } from "./WorkspaceIntegrationErasing";

const meta = preview.meta({
	component: WorkspaceIntegrationErasing,
	parameters: { layout: "padded" },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus is still erasing the data")).toBeVisible();
		await expect(canvas.getByText(/tries again every few minutes/u)).toBeVisible();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
});

export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
	parameters: { chromatic: { viewports: [320] } },
});
