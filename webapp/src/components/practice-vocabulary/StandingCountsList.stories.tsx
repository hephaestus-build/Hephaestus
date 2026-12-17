import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";

import { StandingCountsList } from "./StandingCountsList";

const meta = preview.meta({
	component: StandingCountsList,
	tags: ["autodocs"],
	args: {
		counts: { DEVELOPING: 12, MIXED: 14, STRENGTH: 18, NOT_OBSERVED: 10 },
		"aria-label": "Practices by standing",
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		const legend = canvas.getByRole("list", { name: "Practices by standing" });
		await expect(legend).toBeVisible();
		await expectNoPageOverflow();
		await expectWithinViewport(legend);
	},
});
