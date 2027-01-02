import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Rule } from "./Rule";

const meta = preview.meta({
	component: Rule,
	args: examples.Rule,
	decorators: [
		(Story) => (
			<PartStage name="Rule">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
