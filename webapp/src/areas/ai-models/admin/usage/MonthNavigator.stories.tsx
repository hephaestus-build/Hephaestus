import { useState } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectGenuinelyDisabled } from "@/test/controls";

import { MonthNavigator, type MonthNavigatorProps } from "./MonthNavigator";

const meta = preview.meta({
	component: MonthNavigator,
	parameters: { layout: "centered" },
	args: {
		month: "2026-07",
		canGoNext: true,
		renderMonthLink: (month, props) => <a {...props} href={`?month=${month}`} />,
	},
});

export const Default = meta.story();

export const CurrentMonth = meta.story({
	args: { canGoNext: false },
	play: async ({ canvas }) => {
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Next month" }));
		await expect(canvas.getByRole("link", { name: "Previous month" })).toHaveAttribute(
			"href",
			"?month=2026-06",
		);
	},
});

export const LongMonthLabel = meta.story({
	args: { month: "2026-09" },
});

/** On reaching the current month, Next becomes unavailable. Focus stays on the available direction. */
export const ReachCurrentMonth = meta.story({
	render: (args) => <MonthJourney {...args} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("link", { name: "Next month" }));
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Next month" }));
		await expect(canvas.getByRole("link", { name: "Previous month" })).toHaveFocus();
	},
});

function MonthJourney(args: MonthNavigatorProps) {
	const [month, setMonth] = useState(args.month);
	return (
		<MonthNavigator
			month={month}
			canGoNext={month < "2026-08"}
			renderMonthLink={(target, props) => (
				<a
					{...props}
					href={`?month=${target}`}
					onClick={(event) => {
						event.preventDefault();
						setMonth(target);
					}}
				/>
			)}
		/>
	);
}
