import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { FINAL_PROJECT, TIMELINES } from "./program-examples";
import { toProgramForm } from "./program-form";
import { ProgramTimelines } from "./ProgramTimelines";

const meta = preview.meta({
	component: ProgramTimelines,
	parameters: { layout: "padded" },
	args: {
		saved: toProgramForm(FINAL_PROJECT),
		state: { status: "ready", timelines: TIMELINES },
		outdated: false,
	},
});

/** Four invented people, with how often Hephaestus would write and why it would stay silent. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByText(
				"Hephaestus would write 5 times. It would stay silent once: step already done.",
			),
		).toBeVisible();
		const trigger = canvas.getByRole("button", { name: "Each moment for Milo" });
		await userEvent.click(trigger);
		const moments = within(canvas.getByRole("list", { name: "Moments for Milo" })).getAllByRole(
			"listitem",
		);
		await userEvent.tab();
		await expect(moments[0]).toHaveFocus();
		await userEvent.keyboard("{ArrowDown}");
		await expect(moments[1]).toHaveFocus();
		await expect(
			canvas.getByText("Hephaestus would stay silent: step already done."),
		).toBeVisible();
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

/** A program without moments never makes Hephaestus write first. */
export const NoMoments = meta.story({
	args: {
		saved: toProgramForm({ ...FINAL_PROJECT, moments: [] }),
		state: {
			status: "ready",
			timelines: TIMELINES.map(({ person }) => ({ person, moments: [] })),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("No moment comes up.")).toHaveLength(4);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading the preview" })).toHaveAttribute(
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
