import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { TemplatePicker } from "./EditorChrome";

const meta = preview.meta({
	component: TemplatePicker,
	args: examples.TemplatePicker,
	decorators: [
		(Story) => (
			<PartStage name="TemplatePicker">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
