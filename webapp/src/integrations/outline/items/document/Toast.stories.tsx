import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Toast } from "./EditorChrome";

const meta = preview.meta({
	component: Toast,
	args: examples.Toast,
	decorators: [
		(Story) => (
			<PartStage name="Toast">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
