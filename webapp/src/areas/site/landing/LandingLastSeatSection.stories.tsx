import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LandingLastSeatIllustration, LandingLastSeatSection } from "./LandingLastSeatSection";

const meta = preview.meta({
	component: LandingLastSeatSection,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Example · A fix for double bookings/u)).toBeVisible();
		// It shows what to improve before it says what went well.
		await expect(canvas.getByText("Next step")).toBeVisible();
		await expect(canvas.getByText(/only one person gets the seat/u)).toBeVisible();
	},
});

export const DarkMode = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});

/** The picture of the docs home page (`webapp/scripts/export-assets.ts`). */
export const SceneExport = meta.story({
	render: () => (
		<div
			data-readme-export="feedback-scene"
			className="mx-auto w-224 bg-background p-8 text-foreground"
		>
			<LandingLastSeatIllustration />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Prevent double bookings")).toBeVisible();
	},
});
