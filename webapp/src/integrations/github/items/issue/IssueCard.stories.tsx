import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show the type, labels and people on one issue. */
export const Default = meta.story({
	render: () => <Sample ids={[251]} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Bug")).toBeVisible();
		await expect(canvas.getByText("help wanted")).toBeVisible();
		await expect(canvas.queryByText("bug")).toBeNull();
	},
});
export const Issue = meta.story({ render: () => <Sample ids={[11]} /> });
export const Types = meta.story({ render: () => <Sample ids={[12, 13, 14, 15]} /> });
export const Dependencies = meta.story({ render: () => <Sample ids={[17]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[251]} register="compact" />,
});
