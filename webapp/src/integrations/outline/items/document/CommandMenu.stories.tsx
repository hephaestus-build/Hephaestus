import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { CommandMenu } from "./EditorChrome";

const meta = preview.meta({
	component: CommandMenu,
	args: examples.CommandMenu,
	decorators: [
		(Story) => (
			<PartStage name="CommandMenu">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
