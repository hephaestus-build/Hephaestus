import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";
import { hoursBefore, daysBefore, minutesBefore } from "@/stories/story-clock";
import { Timestamp } from "./Timestamp";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Display when an event happened. */
export const Default = meta.story({ render: () => <Sample ids={[279]} /> });
export const Rounding = meta.story({
	render: () => (
		<ul>
			{[
				minutesBefore(54),
				minutesBefore(55),
				hoursBefore(21),
				daysBefore(6),
				daysBefore(14),
				daysBefore(28),
			].map((at) => (
				<li key={at.getTime()}>
					<Timestamp at={at} asOf={minutesBefore(0)} />
				</li>
			))}
		</ul>
	),
	play: async ({ canvas }) => {
		for (const label of [
			"54 minutes ago",
			"1 hour ago",
			"yesterday",
			"1 week ago",
			"2 weeks ago",
			"1 month ago",
		]) {
			await expect(canvas.getByText(label)).toBeVisible();
		}
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[279]} register="compact" />,
});
