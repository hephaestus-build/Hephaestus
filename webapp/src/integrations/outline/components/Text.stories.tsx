import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Text } from "./Text";

const meta = preview.meta({
	component: Text,
	args: examples.Text,
	decorators: [
		(Story) => (
			<PartStage name="Text">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const XSmall = meta.story({ args: { size: "xsmall", tone: "tertiary" } });
export const Small = meta.story({ args: { size: "small", tone: "secondary" } });
export const Large = meta.story({ args: { size: "large", weight: "medium" } });
export const XLarge = meta.story({ args: { size: "xlarge", weight: "bold" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
