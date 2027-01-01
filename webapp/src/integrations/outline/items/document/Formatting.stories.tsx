import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Formatting } from "./EditorChrome";

const meta = preview.meta({
	component: Formatting,
	args: examples.Formatting,
	decorators: [
		(Story) => (
			<PartStage name="Formatting">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const TemplateTools = meta.story({ args: { template: true } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
