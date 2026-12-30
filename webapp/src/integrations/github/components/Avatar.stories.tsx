import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show the identity attached to an action. */
export const Default = meta.story({ render: () => <Sample ids={[7]} /> });
export const WithoutPicture = meta.story({
	render: () => <Sample ids={[291]} />,
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("MP")).toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[7]} register="compact" />,
});
