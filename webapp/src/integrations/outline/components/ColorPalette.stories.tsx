import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { ColorPalette } from "./ColorPalette";

const meta = preview.meta({
	component: ColorPalette,
	args: examples.ColorPalette,
	decorators: [
		(Story) => (
			<PartStage name="ColorPalette">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
