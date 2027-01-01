import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Mention } from "./Contributors";

const meta = preview.meta({
	component: Mention,
	args: examples.Mention,
	decorators: [
		(Story) => (
			<PartStage name="Mention">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Group = meta.story({ args: { target: { group: "Night crew" } } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
