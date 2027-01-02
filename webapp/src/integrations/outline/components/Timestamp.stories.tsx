import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { minutesBefore } from "@/stories/story-clock";
import { Timestamp } from "./Timestamp";

const meta = preview.meta({
	component: Timestamp,
	args: examples.Timestamp,
	decorators: [
		(Story) => (
			<PartStage name="Timestamp">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Absolute = meta.story({ args: { format: "absolute" } });
export const Long = meta.story({ args: { format: "long" } });
export const JustNow = meta.story({ args: { at: minutesBefore(0) } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
