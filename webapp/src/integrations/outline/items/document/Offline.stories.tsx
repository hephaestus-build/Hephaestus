import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Offline } from "./EditorChrome";

const meta = preview.meta({
	component: Offline,
	args: examples.Offline,
	decorators: [
		(Story) => (
			<PartStage name="Offline">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
