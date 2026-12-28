import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { FINAL_PROJECT, TIMELINES } from "./fixtures";
import { toPlanForm } from "./plan-form";
import { PlanPreview } from "./PlanPreview";

const meta = preview.meta({
	component: PlanPreview,
	parameters: { layout: "padded" },
	args: {
		saved: toPlanForm(FINAL_PROJECT),
		state: { status: "ready", timelines: TIMELINES },
		outdated: false,
	},
});

/** Four invented people, with how often Hephaestus would write and why it would stay silent. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const person = canvas.getByRole("combobox", { name: "Example person" });
		await expect(person).toHaveTextContent("Ana");
		await userEvent.click(person);
		await userEvent.click(await screen.findByRole("option", { name: "Milo" }));
		await expect(person).toHaveTextContent("Milo");
		await expect(
			canvas.getByText(
				"The preview includes a message 5 times. The preview skips a message once (milestone already done).",
			),
		).toBeVisible();
		const trigger = canvas.getByRole("button", { name: "Moments for Milo" });
		await userEvent.click(trigger);
		const moments = within(canvas.getByRole("list", { name: "Moments for Milo" })).getAllByRole(
			"listitem",
		);
		await userEvent.tab();
		await expect(moments[0]).toHaveFocus();
		await userEvent.keyboard("{ArrowDown}");
		await expect(moments[1]).toHaveFocus();
		await expect(canvas.getByText("Skipped — milestone already done")).toBeVisible();
		await expect(canvas.getByText("Tuesday, 19 January 2027 at 09:00")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Narrow = meta.story({
	...Default.input,
	globals: { viewport: { value: "reflow" } },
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
		await expect(canvas.getByText("No scheduled moments")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading preview…" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

const retry = fn();

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: { status: 500 }, pending: false, onRetry: retry },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry (preview)" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
