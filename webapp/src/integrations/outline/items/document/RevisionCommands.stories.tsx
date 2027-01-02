import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { RevisionCommands } from "./EditorChrome";

const meta = preview.meta({
	component: RevisionCommands,
	args: examples.RevisionCommands,
	decorators: [
		(Story) => (
			<PartStage name="RevisionCommands">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Licensed = meta.story({ args: { licensed: true } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
