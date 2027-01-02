import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { TextColor } from "./TextColor";

const meta = preview.meta({
	component: TextColor,
	args: examples.TextColor,
	decorators: [
		(Story) => (
			<PartStage name="TextColor">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Gray = meta.story({ args: { tone: "gray" } });
export const Orange = meta.story({ args: { tone: "orange" } });
export const Green = meta.story({ args: { tone: "green" } });
export const Yellow = meta.story({ args: { tone: "yellow" } });
export const Purple = meta.story({ args: { tone: "purple" } });
export const Pink = meta.story({ args: { tone: "pink" } });
export const Red = meta.story({ args: { tone: "red" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
