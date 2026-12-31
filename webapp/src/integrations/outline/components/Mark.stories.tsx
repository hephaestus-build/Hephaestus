import preview from "#.storybook/preview";
import { Surface } from "@/integrations/outline/components/Surface";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { Mark } from "./Mark";

const meta = preview.meta({
	component: Mark,
	args: examples.Mark,
	decorators: [
		(Story) => (
			<Surface register="native">
				<Story />
			</Surface>
		),
	],
});
export const Default = meta.story();
export const Cover = meta.story({ args: { cover: true } });
export const Decorative = meta.story({ args: { "aria-label": undefined, "aria-hidden": true } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
