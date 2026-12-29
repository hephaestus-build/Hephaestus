import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { LandingConversation } from "./LandingConversation";

const meta = preview.meta({ component: LandingConversation, parameters: { layout: "padded" } });

export const Default = meta.story();

/** The figure of the README and of the docs home, which `scripts/export-assets.ts` takes from here. */
export const ReadmeExport = meta.story({
	render: () => (
		<div
			data-readme-export="landing-hero"
			className="mx-auto w-144 bg-background p-8 text-foreground"
		>
			<LandingConversation />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Example conversation")).toBeVisible();
		await expect(canvas.getByText(/Where would you get stuck/u)).toBeVisible();
	},
});
