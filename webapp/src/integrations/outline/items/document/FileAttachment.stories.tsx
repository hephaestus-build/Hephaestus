import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { FileAttachment } from "./EditorBlocks";

const meta = preview.meta({
	component: FileAttachment,
	args: examples.FileAttachment,
	decorators: [
		(Story) => (
			<PartStage name="FileAttachment">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
