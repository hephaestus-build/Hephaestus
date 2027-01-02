import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { asTabOf, MENTORING } from "@/stories/entry-tabs";

import { OWN_PROGRAM, ownProgramWith } from "./own-program-examples";
import { type OwnProgramsReady, OwnProgramsPage } from "./OwnProgramsPage";

const onChange = fn();
const onMove = fn();
const onLeaveContact = fn();

const ready = (state: Partial<OwnProgramsReady> = {}) => ({
	status: "ready" as const,
	programs: [OWN_PROGRAM],
	pendingChanges: [],
	onChange,
	onMove,
	onLeaveContact,
	...state,
});

const DONE_AT = new Date("2027-01-20T10:00:00Z");

const meta = preview.meta({
	decorators: [withStandardPage],
	component: OwnProgramsPage,
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: { state: ready() },
});

/** Nothing is changed yet, so each step has its original due date. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/^Next:/u)).toHaveTextContent(
			"Next: First demo, due 22 January 2027",
		);
		await expect(canvas.getByText(/Ask Grace Hopper/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Mark as done (First demo)" }));
		await expect(onChange).toHaveBeenLastCalledWith({
			programId: OWN_PROGRAM.id,
			step: "first-demo",
			status: "DONE",
			leftOut: false,
			daysLater: 0,
		});
		await userEvent.click(canvas.getByRole("button", { name: "Move (Final talk)" }));
		await expect(onMove).toHaveBeenLastCalledWith(OWN_PROGRAM.id, "final-talk");
	},
});

/** Mentoring: Programs, as the app shows it: under the name and the tabs of Mentoring. */
export const ProgramsOfMentoring = meta.story({
	decorators: [asTabOf(MENTORING)],
	parameters: { router: { initialUrl: "/w/acme/plans/programs" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Mentoring" })).toBeVisible();
		const tabs = within(canvas.getByRole("navigation", { name: "Mentoring" }));
		await expect(tabs.getByRole("link", { name: "Programs" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(canvas.getByText(/Programs that a workspace admin published/u)).toBeVisible();
	},
});

/** A done step names the day, and the next one is the first that is still open. */
export const StepDone = meta.story({
	args: { state: ready({ programs: [ownProgramWith({ status: "DONE", doneAt: DONE_AT })] }) },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/^Next:/u)).toHaveTextContent("Feedback from three users");
		await expect(canvas.getByText("Marked as done on 20 January 2027.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Mark as not done (First demo)" }));
		await expect(onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ step: "first-demo", status: "OPEN" }),
		);
	},
});

/** The step comes back as it was. */
export const StepLeftOut = meta.story({
	args: { state: ready({ programs: [ownProgramWith({ leftOut: true })] }) },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Left out")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Bring back (First demo)" }));
		await expect(onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ step: "first-demo", status: "OPEN", leftOut: false }),
		);
	},
});

/** The person's own due date stands first, beside the original one. The step keeps its place. */
export const StepMoved = meta.story({
	args: { state: ready({ programs: [ownProgramWith({ daysLater: 20, dueOn: "2027-02-11" })] }) },
	play: async ({ canvas, userEvent }) => {
		const [first] = within(canvas.getByRole("list", { name: /^Steps of/u })).getAllByRole(
			"listitem",
		);
		await expect(first).toHaveTextContent(
			"Due 11 February 2027, originally due 22 January 2027, 20 days later",
		);
		// The move put another step in front of it.
		await expect(canvas.getByText(/^Next:/u)).toHaveTextContent("Feedback from three users");
		await userEvent.click(
			canvas.getByRole("button", { name: "Use the original due date (First demo)" }),
		);
		await expect(onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ step: "first-demo", status: "OPEN", daysLater: 0 }),
		);
	},
});

export const NothingOpen = meta.story({
	args: {
		state: ready({
			programs: [
				ownProgramWith(
					{ status: "DONE", doneAt: DONE_AT },
					{ leftOut: true },
					{ status: "DONE", doneAt: DONE_AT },
				),
			],
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No open steps.")).toBeVisible();
	},
});

/** The person is the one to ask, sees it, and can stop it. */
export const YouAreTheContact = meta.story({
	args: {
		state: ready({
			programs: [{ ...OWN_PROGRAM, contactName: "Ada Lovelace", youAreContact: true }],
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/sees your name as the person to ask/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Take my name off" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(onLeaveContact).not.toHaveBeenCalled();
		await userEvent.click(dialog.getByRole("button", { name: "Take my name off" }));
		await expect(onLeaveContact).toHaveBeenCalledWith(OWN_PROGRAM.id);
	},
});

/** A second program, with a long name and nobody to ask, on the narrowest screen. */
export const SeveralProgramsNarrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	args: {
		state: ready({
			programs: [
				ownProgramWith({ daysLater: 3, dueOn: "2027-01-25" }),
				{
					...OWN_PROGRAM,
					id: "9a1c2a7e-0d4b-4a8e-9b51-1a2b3c4d5e60",
					contactName: undefined,
					program: {
						...OWN_PROGRAM.program,
						name: "First weeks in the team that maintains the authentication-and-authorization-gateway",
					},
				},
			],
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("heading", { level: 2 })).toHaveLength(2);
		await expect(canvas.getAllByText(/^Questions about this program/u)).toHaveLength(1);
	},
});

/** While a change is saved, the other buttons of its step wait. The other steps do not. */
export const SavingAChange = meta.story({
	args: {
		state: ready({
			pendingChanges: [
				{
					programId: OWN_PROGRAM.id,
					step: "first-demo",
					status: "DONE",
					leftOut: false,
					daysLater: 0,
				},
			],
		}),
	},
	play: async ({ canvas, userEvent }) => {
		onChange.mockClear();
		await userEvent.click(canvas.getByRole("button", { name: "Saving… (First demo)" }));
		await userEvent.click(canvas.getByRole("button", { name: "Leave out (First demo)" }));
		await expect(onChange).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("button", { name: "Leave out (Final talk)" }));
		await expect(onChange).toHaveBeenCalledOnce();
	},
});

export const Empty = meta.story({ args: { state: ready({ programs: [] }) } });

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
});
