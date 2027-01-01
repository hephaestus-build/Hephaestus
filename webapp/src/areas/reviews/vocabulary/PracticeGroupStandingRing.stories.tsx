import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PracticeGroupStandingRing } from "./PracticeGroupStandingRing";

/**
 * The distribution of a group's practices, drawn as one arc per standing in the registry's
 * worst-first order. Purely decorative — the same counts appear as text beside it — so it is
 * `aria-hidden`. It takes the counts the legend beside it reads, and comes in two sizes: large
 * beside a summary box, small in a table cell. `ShareRing` draws it, and `ring-arcs.test.ts` holds
 * the arithmetic of the arcs.
 */
const meta = preview.meta({
	component: PracticeGroupStandingRing,
	parameters: { layout: "centered" },
});

/** The two standings that no review has settled are one arc, so five standings draw four arcs. */
export const AllStandings = meta.story({
	args: {
		counts: { DEVELOPING: 2, MIXED: 3, STRENGTH: 4, NO_OPPORTUNITY: 2, NOT_OBSERVED: 1 },
	},
	play: async ({ canvasElement }) => {
		await expect(canvasElement.querySelectorAll("circle")).toHaveLength(4);
	},
});

/** Nothing counted yet: the track is a hairline circle rather than nothing at all. */
export const NoPractices = meta.story({
	args: { counts: {} },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.querySelector("circle")).toHaveAttribute("stroke-width", "1");
	},
});

/** The small ring, in a table cell, with the stroke thicker so the arcs read at that size. */
export const Small = meta.story({
	args: {
		counts: { DEVELOPING: 2, MIXED: 1, STRENGTH: 2 },
		size: "sm",
	},
});
