import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { FINAL_PROJECT, TIMELINES } from "./fixtures";
import { toPlanForm } from "./plan-form";
import { PlanPreview } from "./PlanPreview";

const meta = preview.meta({
	component: PlanPreview,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		saved: toPlanForm(FINAL_PROJECT),
		state: { status: "ready", timelines: TIMELINES },
		outdated: false,
	},
});

/** Four invented people, with how often Hephaestus would write and why it would stay silent. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByText(
				"Hephaestus would write 5 times. It would stay silent once: milestone already done.",
			),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Each moment for Milo" }));
		await expect(
			canvas.getByText("Hephaestus would stay silent: milestone already done."),
		).toBeVisible();
		// Safari writes no comma after the weekday.
		await expect(canvas.getByText(/^Tuesday,? 19 January 2027 at 09:00$/u)).toBeVisible();
	},
});

/** The form holds changes that nobody saved, and the preview says that it does not show them. */
export const WithUnsavedChanges = meta.story({ args: { outdated: true } });

/** The server previews no draft with problems. */
export const DraftHasProblems = meta.story({ args: { state: { status: "problems" } } });

/** A plan without moments never makes Hephaestus write first. */
export const NoMoments = meta.story({
	args: {
		saved: toPlanForm({ ...FINAL_PROJECT, moments: [] }),
		state: {
			status: "ready",
			timelines: TIMELINES.map(({ person }) => ({ person, steps: [] })),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("No moment comes up.")).toHaveLength(4);
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
});
