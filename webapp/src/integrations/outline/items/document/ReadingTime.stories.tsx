import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { ReadingTime } from "./ReadingTime";

const meta = preview.meta({
	component: ReadingTime,
	args: examples.ReadingTime,
	decorators: [
		(Story) => (
			<PartStage name="ReadingTime">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Hours = meta.story({ args: { minutes: 120 } });
export const HoursAndMinutes = meta.story({ args: { minutes: 64 } });
export const Missing = meta.story({ args: { minutes: 0 } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
