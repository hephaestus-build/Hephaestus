import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";

import { OWN_PLAN, ownPlanWith } from "./fixtures";
import { type OwnMentoringPlansReady, OwnMentoringPlansPage } from "./OwnMentoringPlansPage";

const onChange = fn();
const onMove = fn();
const onLeaveContact = fn();

const ready = (state: Partial<OwnMentoringPlansReady> = {}) => ({
	status: "ready" as const,
	plans: [OWN_PLAN],
	pendingChanges: [],
	onChange,
	onMove,
	onLeaveContact,
	...state,
});

const DONE_AT = new Date("2027-01-20T10:00:00Z");

const meta = preview.meta({
	decorators: [withStandardPage],
	component: OwnMentoringPlansPage,
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: { state: ready() },
});

/** Nothing is changed yet, so each date is the date of the plan. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/^Next:/u)).toHaveTextContent(
			"Next: First demo, 22 January 2027",
		);
		await expect(canvas.getByText(/Ask Grace Hopper/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Done (First demo)" }));
		await expect(onChange).toHaveBeenLastCalledWith({
			planId: OWN_PLAN.id,
			milestone: "first-demo",
			status: "DONE",
			daysLater: 0,
		});
		await userEvent.click(canvas.getByRole("button", { name: "Move (Final talk)" }));
		await expect(onMove).toHaveBeenLastCalledWith(OWN_PLAN.id, "final-talk");
	},
});

/** A done milestone names the day, and the next one is the first that is still open. */
export const MilestoneDone = meta.story({
	args: { state: ready({ plans: [ownPlanWith({ status: "DONE", doneAt: DONE_AT })] }) },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/^Next:/u)).toHaveTextContent("Feedback from three users");
		await expect(canvas.getByText("Marked done")).toBeVisible();
		await expect(canvas.getByText(/20 January 2027 at /u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Undo (First demo)" }));
		await expect(onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ milestone: "first-demo", status: "OPEN" }),
		);
	},
});

export const MilestoneLeftOut = meta.story({
	args: { state: ready({ plans: [ownPlanWith({ status: "LEFT_OUT" })] }) },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Left out")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Bring back (First demo)" }));
		await expect(onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ milestone: "first-demo", status: "OPEN" }),
		);
	},
});

/** The person's own date stands first, beside the date of the plan. The milestone keeps its place. */
export const MilestoneMoved = meta.story({
	args: { state: ready({ plans: [ownPlanWith({ daysLater: 20, date: "2027-02-11" })] }) },
	play: async ({ canvas, userEvent }) => {
		const milestones = within(canvas.getByRole("list", { name: /^Milestones of/u }));
		const [first] = milestones.getAllByRole("listitem");
		await expect(first).toHaveTextContent("First demo");
		await expect(milestones.getByText("11 February 2027 · 20 days later")).toBeVisible();
		await expect(milestones.getAllByText("Plan date")).toHaveLength(3);
		// The move put another milestone in front of it.
		await expect(canvas.getByText(/^Next:/u)).toHaveTextContent("Feedback from three users");
		await userEvent.click(canvas.getByRole("button", { name: "Use the plan’s date (First demo)" }));
		await expect(onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ milestone: "first-demo", status: "OPEN", daysLater: 0 }),
		);
	},
});

export const NothingOpen = meta.story({
	args: {
		state: ready({
			plans: [
				ownPlanWith(
					{ status: "DONE", doneAt: DONE_AT },
					{ status: "LEFT_OUT" },
					{ status: "DONE", doneAt: DONE_AT },
				),
			],
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No open milestones.")).toBeVisible();
	},
});

/** The person is the one to ask, sees it, and can stop it. */
export const YouAreTheContact = meta.story({
	args: {
		state: ready({ plans: [{ ...OWN_PLAN, contactName: "Ada Lovelace", youAreContact: true }] }),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/sees your name as the person to ask/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Take my name off" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(onLeaveContact).not.toHaveBeenCalled();
		await userEvent.click(dialog.getByRole("button", { name: "Take my name off" }));
		await expect(onLeaveContact).toHaveBeenCalledWith(OWN_PLAN.id);
	},
});

/** A second plan, with a long name and nobody to ask, on the narrowest screen. */
export const SeveralPlansNarrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	args: {
		state: ready({
			plans: [
				ownPlanWith({ daysLater: 3, date: "2027-01-25" }),
				{
					...OWN_PLAN,
					id: "9a1c2a7e-0d4b-4a8e-9b51-1a2b3c4d5e60",
					contactName: undefined,
					plan: {
						...OWN_PLAN.plan,
						name: "First weeks in the team that maintains the authentication-and-authorization-gateway",
					},
				},
			],
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("heading", { level: 2 })).toHaveLength(2);
		await expect(canvas.getAllByText(/^Questions about this plan/u)).toHaveLength(1);
	},
});

/** While a change is saved, the other buttons of its milestone wait. The other milestones do not. */
export const SavingAChange = meta.story({
	args: {
		state: ready({
			pendingChanges: [
				{ planId: OWN_PLAN.id, milestone: "first-demo", status: "DONE", daysLater: 0 },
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

export const Empty = meta.story({ args: { state: ready({ plans: [] }) } });

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
});

export const MemberPlan = meta.story({
	args: { detail: true },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "Final project plan", level: 1 }),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Done (First demo)" })).toBeVisible();
	},
});

export const ContactOnly = meta.story({
	args: {
		detail: true,
		state: ready({
			plans: [{ ...OWN_PLAN, inAudience: false, youAreContact: true, ownMilestones: [] }],
		}),
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Take my name off" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^Done/u })).toBeNull();
	},
});
