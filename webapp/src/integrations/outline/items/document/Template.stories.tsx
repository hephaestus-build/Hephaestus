import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Template } from "./EditorBlocks";

const meta = preview.meta({
	component: Template,
	args: examples.Template,
	decorators: [
		(Story) => (
			<PartStage name="Template">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Draft = meta.story({ args: { draft: true } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
