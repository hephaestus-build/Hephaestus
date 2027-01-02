import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Progress } from "./Progress";

const meta = preview.meta({
	component: Progress,
	args: examples.Progress,
	decorators: [
		(Story) => (
			<PartStage name="Progress">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Indeterminate = meta.story({ args: { value: undefined } });
export const Starting = meta.story({ args: { value: 0 } });
export const Complete = meta.story({ args: { label: "Imported", value: 100 } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
