import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { withMotionPreference } from "@/stories/motion-preference";

import { LandingCluster, LandingSceneList } from "./LandingVisuals";

const meta = preview.meta({
	component: LandingCluster,
	tags: ["autodocs"],
	parameters: { layout: "fullscreen" },
	decorators: [
		(Story) => (
			<>
				<div aria-hidden className="h-dvh" />
				<LandingSceneList>
					<Story />
				</LandingSceneList>
			</>
		),
	],
	args: {
		children: "An observation on a pull request",
		placement: { column: "full", row: 1 },
		delay: 0,
	},
});

export const AppearsOnScroll = meta.story({
	beforeEach: withMotionPreference(false),
	play: async ({ canvas }) => {
		const item = canvas.getByRole("listitem");
		await expect(item.style.opacity).toBe("0");
		item.scrollIntoView({ block: "center", behavior: "instant" });
		await waitFor(async () => {
			await expect(item).toHaveStyle({ opacity: "1", transform: "none" });
		});
	},
});

export const AtRestUnderReducedMotion = meta.story({
	beforeEach: withMotionPreference(true),
	play: async ({ canvas }) => {
		const item = canvas.getByRole("listitem");
		await expect(item).toHaveStyle({ opacity: "1", transform: "none" });
	},
});
