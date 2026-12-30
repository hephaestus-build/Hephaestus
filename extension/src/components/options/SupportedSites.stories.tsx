import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { SupportedSites } from "~/components/options/SupportedSites";
import { expectNoHorizontalOverflow } from "~/stories/reflow";

const meta = preview.meta({ component: SupportedSites, tags: ["autodocs"] });

export const Narrow = meta.story({
	parameters: { reflow: true },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("GitHub")).toBeVisible();
		await expect(canvas.getByText("GitLab")).toBeVisible();
		await expectNoHorizontalOverflow(canvasElement);
	},
});
