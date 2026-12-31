import preview from "#.storybook/preview";
import { Surface } from "@/integrations/outline/components/Surface";
import { examples } from "@/integrations/outline/foundations/examples";
import { Counter } from "./Counter";

const meta = preview.meta({
	component: Counter,
	args: examples.Counter,
	decorators: [
		(Story) => (
			<Surface register="native">
				<Story />
			</Surface>
		),
	],
});
export const Default = meta.story();
export const Many = meta.story({ args: { count: 1234 } });
export const None = meta.story({ args: { count: 0 } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
