import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { ToggleBlock } from "./EditorBlocks";

const meta = preview.meta({
	component: ToggleBlock,
	args: examples.ToggleBlock,
	decorators: [
		(Story) => (
			<PartStage name="ToggleBlock">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Collapsed = meta.story({
	args: { expanded: false },
	play: async ({ canvas, userEvent }) => {
		const title = canvas.getByText("From the station");
		const text = canvas.getByText(examples.ToggleBlock.body);
		await expect(text).not.toBeVisible();
		await userEvent.click(title);
		await expect(text).toBeVisible();
		await userEvent.click(title);
		await expect(text).not.toBeVisible();
	},
});

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
