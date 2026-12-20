import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { TIME_ZONES } from "@/lib/dates";
import { type CheckIn, CheckInsSection } from "./CheckInsSection";

const onCreate = fn();
const onChangeState = fn();
const onEditSchedule = fn();

const ACTIVE: CheckIn = {
	id: "8f0c2b52-3a4e-4d0e-9a0b-1c2d3e4f5a60",
	state: "ACTIVE",
	aboutGoal: true,
	weekday: "MONDAY",
	localTime: "09:00",
	timeZone: "Europe/Berlin",
	// The section shows this date as written, never relative to now, so a fixed Monday 09:00 in Berlin
	// keeps it on the schedule above.
	nextOccurrenceAt: new Date("2026-12-07T08:00:00Z"),
	revision: 2,
};

const PAUSED: CheckIn = {
	id: "1b7e9d34-5c6f-4a8b-9d0e-2f3a4b5c6d70",
	state: "PAUSED",
	aboutGoal: false,
	weekday: "THURSDAY",
	localTime: "16:30",
	timeZone: "America/New_York",
	revision: 5,
};

const STOPPED: CheckIn = {
	id: "4c3d2e1f-0a9b-4c8d-8e7f-6a5b4c3d2e10",
	state: "STOPPED",
	aboutGoal: false,
	weekday: "FRIDAY",
	localTime: "11:00",
	timeZone: "Europe/Berlin",
	revision: 9,
};

const ready = {
	status: "ready",
	checkIns: [ACTIVE, PAUSED],
	hasGoal: true,
	defaultTimeZone: "Europe/Berlin",
	zones: TIME_ZONES,
	onCreate,
	onChangeState,
	onEditSchedule,
} as const;

/** The line on the form and on each active or paused check-in until a release sends them. */
const NOT_SENT_YET = "Hephaestus saves your check-ins. Sending them is not available yet.";

const meta = preview.meta({
	component: CheckInsSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { state: ready },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
});

/**
 * An active check-in shows its next occurrence and Pause; a paused one shows Resume, its reverse. Each
 * saved check-in, and the form, says that Hephaestus does not send it yet.
 */
export const ActiveAndPaused = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Next: /u)).toBeVisible();
		const saved = canvas.getByRole("list", { name: "Your check-ins" });
		await expect(within(saved).getAllByText(NOT_SENT_YET)).toHaveLength(2);
		await expect(canvas.getAllByText(NOT_SENT_YET)).toHaveLength(3);
		await expect(canvas.getByText("Paused. Resume it to make it active again.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Pause" }));
		await expect(onChangeState).toHaveBeenCalledWith(ACTIVE, "PAUSED");
		await userEvent.click(canvas.getByRole("button", { name: "Resume" }));
		await expect(onChangeState).toHaveBeenCalledWith(PAUSED, "ACTIVE");
	},
});

/** Stop is final, so it asks first; Keep it changes nothing. */
export const StopAsksFirst = meta.story({
	args: { state: { ...ready, checkIns: [ACTIVE] } },
	play: async ({ canvas }) => {
		onChangeState.mockClear();
		await userEvent.click(canvas.getByRole("button", { name: "Stop" }));
		await expect(onChangeState).not.toHaveBeenCalled();
		await expect(await screen.findByText(/Stopping ends this check-in/u)).toBeVisible();
		await userEvent.click(await screen.findByRole("button", { name: "Stop check-in" }));
		await expect(onChangeState).toHaveBeenCalledWith(ACTIVE, "STOPPED");
	},
});

/** A stopped check-in has no controls. Its reverse is a new check-in. */
export const Stopped = meta.story({
	args: { state: { ...ready, checkIns: [STOPPED] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Stopped. Add a new check-in to start again.")).toBeVisible();
		const saved = canvas.getByRole("list", { name: "Your check-ins" });
		await expect(within(saved).queryByText(NOT_SENT_YET)).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Stop" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Resume" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Edit" })).toBeNull();
	},
});

/** Edit moves the schedule in place, starting from the current one; the check-in keeps its id. */
export const EditSchedule = meta.story({
	args: { state: { ...ready, checkIns: [ACTIVE] } },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit" }));
		const editor = canvas.getByRole("form", { name: "Change the schedule" });
		await expect(within(editor).getByLabelText("Time")).toHaveValue("09:00");
		await userEvent.click(within(editor).getByRole("combobox", { name: "Day" }));
		await userEvent.click(await screen.findByRole("option", { name: "Wednesday" }));
		await userEvent.click(within(editor).getByRole("button", { name: "Save schedule" }));
		await expect(onEditSchedule).toHaveBeenCalledWith(ACTIVE, {
			weekday: "WEDNESDAY",
			localTime: "09:00",
			timeZone: "Europe/Berlin",
		});
	},
});

/** Cancel closes the editor and changes nothing. */
export const EditCancelled = meta.story({
	args: { state: { ...ready, checkIns: [PAUSED] } },
	play: async ({ canvas }) => {
		onEditSchedule.mockClear();
		await userEvent.click(canvas.getByRole("button", { name: "Edit" }));
		await userEvent.click(canvas.getByRole("button", { name: "Cancel" }));
		await expect(canvas.queryByRole("form", { name: "Change the schedule" })).toBeNull();
		await expect(onEditSchedule).not.toHaveBeenCalled();
	},
});

export const Empty = meta.story({
	args: { state: { ...ready, checkIns: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You have no check-ins.")).toBeVisible();
		await expect(canvas.getByText(NOT_SENT_YET)).toBeVisible();
	},
});

/** A new check-in starts on Monday at 09:00 in the browser's zone. */
export const AddCheckIn = meta.story({
	args: { state: { ...ready, checkIns: [] } },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("checkbox", { name: "Follow up on your goal" }));
		await userEvent.click(canvas.getByRole("button", { name: "Add check-in" }));
		await expect(onCreate).toHaveBeenCalledWith({
			weekday: "MONDAY",
			localTime: "09:00",
			timeZone: "Europe/Berlin",
			aboutGoal: true,
		});
	},
});

/** Without an account goal, there is nothing to follow up. */
export const NoGoal = meta.story({
	args: { state: { ...ready, hasGoal: false } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("checkbox")).toBeNull();
	},
});

export const Creating = meta.story({
	args: { state: { ...ready, pendingId: "new" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Add check-in" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Pause" })).toBeDisabled();
	},
});

/**
 * The stale-revision refusal: the check-in changed elsewhere first. The current one shows, read again
 * at its new revision, so an open editor closes, and the person makes the change again.
 */
export const ChangedElsewhere = meta.story({
	args: { state: { ...ready, problem: { kind: "stale" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This check-in changed somewhere else")).toBeVisible();
	},
});

/** A change to a check-in that was stopped elsewhere, its schedule included, is refused with its label. */
export const EditRefusedAsStopped = meta.story({
	args: { state: { ...ready, checkIns: [STOPPED], problem: { kind: "stopped" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This check-in is stopped")).toBeVisible();
		await expect(canvas.getByText(/its schedule cannot either/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Edit" })).toBeNull();
	},
});

/** The uniform not-found: the check-in is gone, and the message says no more. */
export const Unavailable = meta.story({
	args: { state: { ...ready, checkIns: [PAUSED], problem: { kind: "unavailable" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This check-in is no longer available")).toBeVisible();
	},
});

/**
 * The goal was forgotten elsewhere before a check-in that follows it up was added. Nothing was added,
 * and with the goal gone, the form no longer offers the follow-up.
 */
export const GoalGone = meta.story({
	args: { state: { ...ready, hasGoal: false, problem: { kind: "no-goal" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You have no goal to check in on")).toBeVisible();
		await expect(canvas.queryByRole("checkbox")).toBeNull();
	},
});

export const SaveFailed = meta.story({
	args: {
		state: { ...ready, problem: { kind: "failed", error: { status: 500, title: "Server error" } } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your change was not saved")).toBeVisible();
	},
});

/** A state or day that this release does not know claims nothing about it and offers no control. */
export const UnknownCodes = meta.story({
	args: {
		state: { ...ready, checkIns: [{ ...PAUSED, state: "SNOOZED", weekday: "WEEKDAYS" }] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unknown state")).toBeVisible();
		await expect(canvas.getByText(/^Every week at 16:30/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Pause" })).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.queryByText(NOT_SENT_YET)).toBeNull();
	},
});

export const LoadError = meta.story({
	args: { state: { pending: false, status: "error", error: { status: 503 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/could not load your check-ins/iu)).toBeVisible();
		await expect(canvas.queryByText(NOT_SENT_YET)).toBeNull();
	},
});
