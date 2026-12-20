import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectGenuinelyDisabled } from "@/test/controls";

import { MonthNavigator } from "./MonthNavigator";

const meta = preview.meta({
	component: MonthNavigator,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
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
