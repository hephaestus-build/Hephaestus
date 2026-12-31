import { cn } from "cn";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { hoursBefore, daysBefore, minutesBefore } from "@/stories/story-clock";
import { Timestamp } from "./Timestamp";
import s from "@/integrations/github/foundations/Primer.module.css";

const timestampExample = (r: Register) => (
	<div className={cn(s.base, s.group)}>
		{[minutesBefore(0), minutesBefore(13), hoursBefore(2), daysBefore(1), daysBefore(76)].map(
			(at) => (
				<Timestamp key={at.getTime()} at={at} asOf={minutesBefore(0)} register={r} />
			),
		)}
	</div>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Display when an event happened. */
export const Default = meta.story({ render: () => timestampExample("native") });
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
	render: () => timestampExample("compact"),
});
