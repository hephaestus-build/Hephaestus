import preview from "#.storybook/preview";
import { Surface } from "@/integrations/outline/components/Surface";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { Highlight } from "./Highlight";

const meta = preview.meta({
	component: Highlight,
	args: examples.Highlight,
	decorators: [
		(Story) => (
			<Surface register="native">
				<Story />
			</Surface>
		),
	],
});
export const Default = meta.story();
export const Gray = meta.story({ args: { tone: "gray" } });
export const Orange = meta.story({ args: { tone: "orange" } });
export const Green = meta.story({ args: { tone: "green" } });
export const Blue = meta.story({ args: { tone: "blue" } });
export const Purple = meta.story({ args: { tone: "purple" } });
export const Pink = meta.story({ args: { tone: "pink" } });
export const Red = meta.story({ args: { tone: "red" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
