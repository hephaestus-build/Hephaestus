import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { UsageGuide } from "~/components/options/UsageGuide";
import { expectNoHorizontalOverflow } from "~/stories/reflow";

const meta = preview.meta({ component: UsageGuide, tags: ["autodocs"] });

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "On the work itself" })).toBeVisible();
		await expect(canvas.getByText(/Open a code change or issue/u)).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "You confirm every change" })).toBeVisible();
	},
});

export const Narrow = meta.story({
	parameters: { reflow: true },
	play: async ({ canvasElement }) => {
		await expectNoHorizontalOverflow(canvasElement);
	},
});
