import { fireEvent, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { assert, describe, expect, it, vi } from "vitest";

import { type CheckIn, CheckInsSection, type CheckInsSectionState } from "./CheckInsSection";

const ACTIVE: CheckIn = {
	id: "active",
	state: "ACTIVE",
	aboutGoal: true,
	weekday: "MONDAY",
	localTime: "09:00",
	timeZone: "Europe/Berlin",
	nextOccurrenceAt: new Date("2026-12-07T08:00:00Z"),
	revision: 2,
};

const PAUSED: CheckIn = {
	id: "paused",
	state: "PAUSED",
	aboutGoal: false,
	weekday: "THURSDAY",
	localTime: "16:30",
	timeZone: "America/New_York",
	revision: 5,
};

const STOPPED: CheckIn = {
	id: "stopped",
	state: "STOPPED",
	aboutGoal: false,
	weekday: "FRIDAY",
	localTime: "11:00",
	timeZone: "Europe/Berlin",
	revision: 9,
};

type Ready = Extract<CheckInsSectionState, { status: "ready" }>;

function ready(
	fields: Partial<Omit<Ready, "status" | "onCreate" | "onChangeState" | "onEditSchedule">> = {},
) {
	return {
		status: "ready",
		checkIns: [ACTIVE, PAUSED],
		hasGoal: true,
		defaultTimeZone: "Europe/Berlin",
		zones: ["America/New_York", "Europe/Berlin", "UTC"],
		onCreate: vi.fn(),
		onChangeState: vi.fn(),
		onEditSchedule: vi.fn(),
		...fields,
	} satisfies CheckInsSectionState;
}

/** The row of the check-in whose schedule reads `when`. */
function row(when: string) {
	const item = screen.getByText(when, { exact: false }).closest("[role='listitem']");
	assert.instanceOf(item, HTMLElement);
	return within(item);
}

describe("CheckInsSection", () => {
	it("shows each check-in's schedule, state and next occurrence in its own zone", () => {
		render(<CheckInsSection state={ready()} />);

		const active = row("Every Monday at 09:00 (Europe/Berlin)");
		active.getByText("Active");
		active.getByText("About your goal");
		active.getByText("Next: Monday, 7 December 2026 at 09:00");
		const paused = row("Every Thursday at 16:30 (America/New_York)");
		paused.getByText("Paused");
		paused.getByText("Paused. Resume it to make it active again.");
	});

	it("pauses an active check-in and resumes a paused one", async () => {
		const state = ready();
		render(<CheckInsSection state={state} />);

		await userEvent.click(row("Every Monday").getByRole("button", { name: "Pause" }));
		await userEvent.click(row("Every Thursday").getByRole("button", { name: "Resume" }));

		expect(state.onChangeState.mock.calls).toStrictEqual([
			[ACTIVE, "PAUSED"],
			[PAUSED, "ACTIVE"],
		]);
	});

	it("asks before it stops a check-in, and Keep it changes nothing", async () => {
		const state = ready({ checkIns: [ACTIVE] });
		render(<CheckInsSection state={state} />);

		await userEvent.click(screen.getByRole("button", { name: "Stop" }));
		let dialog = await screen.findByRole("alertdialog", { name: "Stop this check-in?" });
		await userEvent.click(within(dialog).getByRole("button", { name: "Keep it" }));
		expect(state.onChangeState).not.toHaveBeenCalled();

		await userEvent.click(screen.getByRole("button", { name: "Stop" }));
		dialog = await screen.findByRole("alertdialog", { name: "Stop this check-in?" });
		await userEvent.click(within(dialog).getByRole("button", { name: "Stop check-in" }));
		expect(state.onChangeState.mock.calls).toStrictEqual([[ACTIVE, "STOPPED"]]);
	});

	it("says on the form and on each active or paused check-in that it is saved, not sent yet", () => {
		render(<CheckInsSection state={ready({ checkIns: [ACTIVE, PAUSED, STOPPED] })} />);

		const line = "Hephaestus saves your check-ins. Sending them is not available yet.";
		row("Every Monday at 09:00 (Europe/Berlin)").getByText(line);
		row("Every Thursday at 16:30 (America/New_York)").getByText(line);
		expect(row("Every Friday at 11:00 (Europe/Berlin)").queryByText(line)).toBeNull();
		within(screen.getByRole("form", { name: "New check-in" })).getByText(line);
	});

	it("offers no change to a stopped check-in", () => {
		render(<CheckInsSection state={ready({ checkIns: [STOPPED] })} />);

		const stopped = row("Every Friday at 11:00 (Europe/Berlin)");
		stopped.getByText("Stopped. Add a new check-in to start again.");
		expect(stopped.queryAllByRole("button")).toStrictEqual([]);
	});

	it("moves a check-in to a new time, and Cancel closes the editor without a change", async () => {
		const state = ready({ checkIns: [ACTIVE] });
		render(<CheckInsSection state={state} />);

		await userEvent.click(screen.getByRole("button", { name: "Edit" }));
		const editor = screen.getByRole("form", { name: "Change the schedule" });
		fireEvent.change(within(editor).getByLabelText("Time"), { target: { value: "10:30" } });
		await userEvent.click(within(editor).getByRole("button", { name: "Save schedule" }));
		expect(state.onEditSchedule.mock.calls).toStrictEqual([
			[ACTIVE, { weekday: "MONDAY", localTime: "10:30", timeZone: "Europe/Berlin" }],
		]);

		await userEvent.click(within(editor).getByRole("button", { name: "Cancel" }));
		expect(screen.queryByRole("form", { name: "Change the schedule" })).toBeNull();
	});

	it("adds a check-in that follows up on the goal", async () => {
		const state = ready({ checkIns: [] });
		render(<CheckInsSection state={state} />);
		screen.getByText("You have no check-ins.");

		await userEvent.click(screen.getByRole("checkbox", { name: "Follow up on your goal" }));
		await userEvent.click(screen.getByRole("button", { name: "Add check-in" }));

		expect(state.onCreate.mock.calls).toStrictEqual([
			[{ weekday: "MONDAY", localTime: "09:00", timeZone: "Europe/Berlin", aboutGoal: true }],
		]);
	});

	it("offers no goal follow-up without a goal", async () => {
		const state = ready({ checkIns: [], hasGoal: false });
		render(<CheckInsSection state={state} />);

		expect(screen.queryByRole("checkbox", { name: "Follow up on your goal" })).toBeNull();
		await userEvent.click(screen.getByRole("button", { name: "Add check-in" }));
		expect(state.onCreate.mock.calls).toStrictEqual([
			[{ weekday: "MONDAY", localTime: "09:00", timeZone: "Europe/Berlin", aboutGoal: false }],
		]);
	});

	it("holds every change while one is out", () => {
		render(<CheckInsSection state={ready({ pendingId: "new" })} />);

		expect(screen.getByRole("button", { name: "Add check-in" })).toHaveProperty("disabled", true);
		expect(row("Every Monday").getByRole("button", { name: "Pause" })).toHaveProperty(
			"disabled",
			true,
		);
	});

	it.each([
		["stale", "This check-in changed somewhere else"],
		["stopped", "This check-in is stopped"],
		["unavailable", "This check-in is no longer available"],
	] as const)("says why a %s change did not apply", (kind, title) => {
		const { rerender } = render(<CheckInsSection state={ready()} />);
		const region = screen.getByRole("status");
		expect(region.textContent).toBe("");

		rerender(<CheckInsSection state={ready({ problem: { kind } })} />);

		within(region).getByText(title);
	});

	it("says a failed change was not saved", () => {
		render(
			<CheckInsSection
				state={ready({ problem: { kind: "failed", error: new Error("Network down") } })}
			/>,
		);

		screen.getByText("Your change was not saved");
	});

	it("names a state this release does not know, and offers no change to it", () => {
		render(<CheckInsSection state={ready({ checkIns: [{ ...PAUSED, state: "ARCHIVED" }] })} />);

		const unknown = row("at 16:30 (America/New_York)");
		unknown.getByText("Unknown state");
		expect(unknown.queryAllByRole("button")).toStrictEqual([]);
	});

	it("shows no check-ins while they load", () => {
		render(<CheckInsSection state={{ status: "loading" }} />);

		expect(screen.queryByRole("list")).toBeNull();
		expect(screen.queryByRole("button", { name: "Add check-in" })).toBeNull();
	});

	it("offers Retry when the check-ins cannot load", async () => {
		const onRetry = vi.fn();
		render(
			<CheckInsSection
				state={{ pending: false, status: "error", error: new Error("Network down"), onRetry }}
			/>,
		);

		await userEvent.click(screen.getByRole("button", { name: "Retry" }));
		expect(onRetry).toHaveBeenCalledOnce();
	});
});
