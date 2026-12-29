import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Expand the list of child issues and see which ones closed. */
export const Default = meta.story({
	render: () => <Sample ids={[16]} />,
	play: async ({ canvas, userEvent }) => {
		const heading = canvas.getByText("Sub-issues");
		const title = canvas.getByText("Add a trip across midnight");
		await expect(title).toBeVisible();
		await userEvent.click(heading);
		await expect(title).not.toBeVisible();
		await userEvent.click(heading);
		await expect(title).toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[16]} register="compact" />,
});
