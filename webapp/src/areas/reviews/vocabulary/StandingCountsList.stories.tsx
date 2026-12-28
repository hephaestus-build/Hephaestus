import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";

import { StandingCountsList } from "./StandingCountsList";

const meta = preview.meta({
	component: StandingCountsList,
	args: {
		counts: { DEVELOPING: 12, MIXED: 14, STRENGTH: 18, NOT_OBSERVED: 10 },
		"aria-label": "Practices by standing",
	},
});

export const Filterable = meta.story({
	args: { filter: { selected: "MIXED", onSelect: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("button", { name: /Mixed/u })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		await userEvent.click(canvas.getByRole("button", { name: /No standing yet/u }));
		await expect(args.filter?.onSelect).toHaveBeenCalledWith("NOT_OBSERVED");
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
