import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { PreviewPending } from "./PreviewPending";

const label = "web#18 Save the last stop";

const meta = preview.meta({
	component: PreviewPending,
	parameters: { layout: "padded" },
	args: { label },
	render: (args) => (
		<div className="w-80 text-sm">
			<PreviewPending {...args} />
		</div>
	),
});

/**
 * The code of the preview takes more than a second: the name of the item stays, and the shape of the
 * card appears below it.
 */
export const Default = meta.story({
	parameters: { chromatic: { delay: 1500 } },
	play: async ({ canvas }) => {
		// A load of less than a second shows the name alone.
		await expect(canvas.getByText(label)).toBeVisible();
		await expect(canvas.queryByText("Loading preview…")).toBeNull();
		await canvas.findByText("Loading preview…", undefined, { timeout: 5000 });
		await expect(canvas.getByText(label)).toBeVisible();
	},
});
