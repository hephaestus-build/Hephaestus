import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Notice } from "./EditorBlocks";

const meta = preview.meta({
	component: Notice,
	args: examples.Alert,
	decorators: [
		(Story) => (
			<PartStage name="Alert">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Tip = meta.story({ args: { type: "tip" } });
export const Warning = meta.story({ args: { type: "warning" } });
export const Success = meta.story({ args: { type: "success" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
