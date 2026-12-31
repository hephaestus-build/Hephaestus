import preview from "#.storybook/preview";
import { Surface } from "@/integrations/outline/components/Surface";
import { examples } from "@/integrations/outline/foundations/examples";
import { ReadingTime } from "./ReadingTime";

const meta = preview.meta({
	component: ReadingTime,
	args: examples.ReadingTime,
	decorators: [
		(Story) => (
			<Surface register="native">
				<Story />
			</Surface>
		),
	],
});
export const Default = meta.story();
export const Hours = meta.story({ args: { minutes: 120 } });
export const HoursAndMinutes = meta.story({ args: { minutes: 64 } });
export const Missing = meta.story({ args: { minutes: 0 } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
