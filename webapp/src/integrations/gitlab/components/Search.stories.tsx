import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

import { expect } from "storybook/test";

// Find an example by name.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-246" /> });
export const FilterSections = meta.story({
	render: () => <GuideSample id="GL-246" />,
	play: async ({ canvas, userEvent }) => {
		const input = canvas.getByRole("searchbox");
		await userEvent.type(input, "xyz");
		await expect(canvas.getByText("No matching sections")).toBeVisible();
		await userEvent.clear(input);
		await userEvent.type(input, "issue");
		await expect(canvas.getByText("Issues")).toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-246" />,
});
