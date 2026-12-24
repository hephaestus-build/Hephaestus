import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { withAnimationTime } from "@/stories/animation-time";
import { holdTimers } from "@/stories/held-timers";
import { withMotionPreference } from "@/stories/motion-preference";

import { ARRIVAL_STILL_MS, ArrivalHighlight } from "./ArrivalHighlight";

const meta = preview.meta({
	component: ArrivalHighlight,
	parameters: { layout: "padded" },
	args: { onDone: fn() },
	render: (args) => (
		<div className="relative rounded-xl border p-6 text-sm">
			<ArrivalHighlight {...args} />
			The card a link arrived at.
		</div>
	),
});

/**
 * The sheen crosses once: a band of the highlight wash, skewed, sweeps from left to right, then the
 * highlight is gone and the caller hears it ended. No pulse, no repeat.
 */
export const SweepsOnce = meta.story({
	beforeEach: withMotionPreference(false),
	decorators: [withAnimationTime()],
	play: async ({ args, canvasElement }) => {
		const band = canvasElement.querySelector<HTMLElement>("[data-arrival-sheen]");
		const animation = band?.getAnimations()[0];
		if (animation === undefined) {
			throw new Error("The highlight must sweep");
		}
		await expect(band?.className).toContain("via-highlight/15");
		await expect(band?.getAnimations()).toHaveLength(1);
		await expect(animation.effect?.getComputedTiming().iterations).toBe(1);
		animation.finish();
		await waitFor(async () => {
			await expect(canvasElement.querySelector("[data-arrival-highlight]")).toBeNull();
			await expect(args.onDone).toHaveBeenCalledOnce();
		});
	},
});

const stillWash = holdTimers(ARRIVAL_STILL_MS);

export const StillWashUnderReducedMotion = meta.story({
	beforeEach: [withMotionPreference(true), stillWash.beforeEach],
	play: async ({ args, canvasElement }) => {
		const highlight = canvasElement.querySelector("[data-arrival-highlight]");
		await expect(highlight).toHaveAttribute("data-arrival-highlight", "still");
		await expect(highlight?.getAnimations({ subtree: true })).toHaveLength(0);
		await expect(args.onDone).not.toHaveBeenCalled();
		stillWash.elapse();
		await waitFor(async () => {
			await expect(highlight?.isConnected).toBe(false);
			await expect(args.onDone).toHaveBeenCalledOnce();
		});
	},
});
