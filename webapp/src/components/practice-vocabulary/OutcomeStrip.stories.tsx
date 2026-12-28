import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { OUTCOME_DEFS } from "./outcome-defs";
import { OutcomeStrip } from "./OutcomeStrip";
import { REVIEW_STATUS_DEFS } from "./review-status-defs";

const observations = [
	{ key: "met", def: OUTCOME_DEFS.MET, count: 48, link: <a href="#met" /> },
	{ key: "not-met", def: OUTCOME_DEFS.NOT_MET, count: 19, link: <a href="#not-met" /> },
	{ key: "could-not-determine", def: OUTCOME_DEFS.COULD_NOT_DETERMINE, count: 12 },
	{ key: "does-not-apply", def: OUTCOME_DEFS.DOES_NOT_APPLY, count: 26 },
];

const meta = preview.meta({
	component: OutcomeStrip,
	args: { label: "Observations by outcome", slots: observations },
	argTypes: { slots: { control: false } },
});

export const Observations = meta.story({
	play: async ({ canvas, userEvent }) => {
		const met = canvas.getByRole("link", { name: "48 met" });
		await userEvent.tab();
		await expect(met).toHaveFocus();
		await expect(met).toHaveAttribute("href", "#met");
		await expect(canvas.getByText("could not determine")).toBeVisible();
		await expect(canvas.getByText("does not apply")).toBeVisible();
	},
});

export const Reviews = meta.story({
	args: {
		label: "Reviews by outcome",
		slots: [
			{ key: "complete", def: REVIEW_STATUS_DEFS.COMPLETE, count: 25 },
			{ key: "partial", def: REVIEW_STATUS_DEFS.PARTIAL, count: 10 },
			{ key: "failed", def: REVIEW_STATUS_DEFS.FAILED, count: 5 },
		],
	},
});

export const CountWithheld = meta.story({
	args: {
		slots: [{ key: "met", def: OUTCOME_DEFS.MET, count: 0, missing: 1, link: <a href="#met" /> }],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("met: Not shown")).toBeVisible();
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

export const DeliveryStates = meta.story({
	args: {
		label: "Delivery states",
		slots: [
			{
				key: "unconfirmed",
				def: REVIEW_STATUS_DEFS.PARTIAL,
				label: "unconfirmed",
				count: 4,
				color: "var(--chart-3)",
			},
			{
				key: "rejected",
				def: REVIEW_STATUS_DEFS.FAILED,
				label: "rejected",
				count: 2,
				color: "var(--muted-foreground)",
			},
		],
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("list", { name: "Delivery states" })).toBeVisible();
		const colors = [...canvasElement.querySelectorAll('[data-slot="outcome-segment"]')].map(
			(segment) => getComputedStyle(segment).backgroundColor,
		);
		await expect(new Set(colors).size).toBe(2);
	},
});

export const Empty = meta.story({
	args: { slots: observations.map((slot) => ({ ...slot, count: 0 })) },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list")).not.toBeInTheDocument();
	},
});
