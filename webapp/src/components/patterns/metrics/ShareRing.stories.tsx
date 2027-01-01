import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { ShareRing } from "./ShareRing";

const parts = (attention: number, mixed: number, well: number) => [
	{ key: "attention", value: attention, colorClass: "text-destructive" },
	{ key: "mixed", value: mixed, colorClass: "text-warning" },
	{ key: "well", value: well, colorClass: "text-success" },
];

const arcs = (canvasElement: HTMLElement) => [...canvasElement.querySelectorAll("circle")];

/**
 * How one whole divides into a few parts, as a ring. `ring-arcs.test.ts` holds the arithmetic of
 * the arcs. The stories show the shapes that real places have.
 */
const meta = preview.meta({
	component: ShareRing,
	parameters: { layout: "centered" },
	args: { parts: parts(2, 3, 7) },
});

export const Default = meta.story({
	play: async ({ canvasElement }) => {
		await expect(arcs(canvasElement)).toHaveLength(3);
		await expect(canvasElement.querySelector("svg")).toHaveAttribute("aria-hidden", "true");
	},
});

export const InATableCell = meta.story({ args: { size: "md" } });

export const InARowOfAList = meta.story({ args: { size: "sm" } });

/** One part is the whole, so the ring closes. */
export const OnePartIsTheWhole = meta.story({
	args: { parts: parts(0, 0, 5) },
	play: async ({ canvasElement }) => {
		await expect(arcs(canvasElement)).toHaveLength(1);
	},
});

/** 1 of 200 keeps the least length of an arc, which is more than its share. */
export const ATinyPart = meta.story({ args: { parts: parts(1, 0, 199) } });

/** Nothing counted: one thin circle, so the place of the ring does not stay empty. */
export const NoValues = meta.story({
	args: { parts: parts(0, 0, 0) },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.querySelector("circle")).toHaveAttribute("stroke-width", "1");
	},
});
