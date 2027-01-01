import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";

import {
	InstanceResearchReservedDays,
	type ResearchReservedPeriod,
} from "./InstanceResearchReservedDays";

const utc = (day: string) => new Date(`${day}T00:00:00Z`);

const undated: ResearchReservedPeriod = {
	workspaceId: "2",
	workspaceLabel: "Intro Course",
	days: { lastDay: utc("2026-05-08") },
};
const dated: ResearchReservedPeriod = {
	workspaceId: "3",
	workspaceLabel: "Design Lab",
	days: { firstDay: utc("2026-06-01"), lastDay: utc("2026-06-07") },
};
const exported: ResearchReservedPeriod = {
	workspaceId: "3",
	workspaceLabel: "Design Lab",
	datasetId: "6f1c2b8e-4d3a-4f6b-9a1e-2c7d8e9f0a1b",
	days: { firstDay: utc("2026-07-01"), lastDay: utc("2026-07-01") },
};

const meta = preview.meta({
	component: InstanceResearchReservedDays,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", revision: 1, periods: [undated, dated, exported] },
		workspaces: [
			{ id: "2", label: "Intro Course (intro-course)" },
			{ id: "3", label: "Design Lab (design-lab)" },
		],
		pending: false,
		onCheck: fn(),
		onReserve: fn(),
		onNarrow: fn(),
	},
});

/** The days of a recorded export show their dataset and offer no change. */
export const ReservedAndExported = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("cell", { name: "Every day through 8 May 2026" })).toBeVisible();
		await expect(canvas.getByRole("cell", { name: "1 July 2026" })).toBeVisible();
		await expect(canvas.getAllByRole("button", { name: /^Change /u })).toHaveLength(2);
		await userEvent.click(
			canvas.getByRole("button", { name: "Change Every day through 8 May 2026 of Intro Course" }),
		);
		const dialog = within(await screen.findByRole("dialog", { name: "Change reserved days" }));
		await expectSettledVisible(
			dialog.getByText(/Intro Course: Every day through 8 May 2026\. A new export/u),
		);
	},
});

/** Nothing is read until the admin checks; each check loads the current records. */
export const NotCheckedYet = meta.story({
	args: { state: { status: "unchecked" } },
	play: async ({ canvas, args, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Check reserved days" }));
		await expect(args.onCheck).toHaveBeenCalledOnce();
	},
});

export const Checking = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Checking…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const NoReservedDays = meta.story({
	args: { state: { status: "ready", revision: 1, periods: [] } },
});

export const CheckFailed = meta.story({
	args: {
		state: { status: "error", error: { status: 503, title: "Unavailable" }, pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not check the reserved days")).toBeVisible();
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});

/** Another admin changed the period first. */
export const ChangeRefused = meta.story({
	args: {
		actionError: {
			status: 409,
			detail: "These reserved days changed. Check the reserved days again.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your change was not saved")).toBeVisible();
	},
});

/** A lost answer can follow a saved change, so the page does not claim that nothing changed. */
export const ChangeUnconfirmed = meta.story({
	args: { actionError: { status: 502, title: "Bad gateway" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not confirm whether the days changed")).toBeVisible();
		await expect(canvas.queryByText("Your change was not saved")).toBeNull();
	},
});

export const Saving = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: /^Change 1\s*–\s*7 June 2026 of Design Lab$/u }),
		).toHaveAttribute("aria-disabled", "true");
	},
});

export const NarrowScreen = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const range = document.createRange();
		for (const reason of canvas.getAllByText("No export record here")) {
			range.selectNodeContents(reason);
			await expect(range.getClientRects()).toHaveLength(1);
		}
	},
});
