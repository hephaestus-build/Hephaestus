import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { EVERYWHERE, GOAL, NOWHERE, OF_DELETED_WORKSPACE, OUTCOME_GOAL } from "./goal-examples";
import { GoalsSection, type GoalsSectionProps } from "./GoalsSection";

const ready = (
	part: Partial<Extract<GoalsSectionProps["state"], { status: "ready" }>>,
): GoalsSectionProps["state"] => ({
	status: "ready",
	goals: [GOAL, EVERYWHERE, NOWHERE],
	failed: null,
	...part,
});

const meta = preview.meta({
	component: GoalsSection,
	parameters: { layout: "padded" },
	args: { state: ready({}), onWrite: fn(), onRemove: fn(), onChange: fn() },
});

/** A goal counts where it was written until the person lets it count in all workspaces. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const places = canvas.getByRole("combobox", { name: `Workspaces that use ${GOAL.words}` });
		await expect(places).toHaveTextContent("Only Acme");
		await userEvent.click(places);
		await userEvent.click(await screen.findByRole("option", { name: "All workspaces" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(GOAL, { everywhere: true });
		await userEvent.click(canvas.getByRole("combobox", { name: `State of ${GOAL.words}` }));
		await userEvent.click(await screen.findByRole("option", { name: "Not in use" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(GOAL, { state: "ENDED" });
	},
});

/** The person takes back that a goal counts everywhere. */
export const BackToOneWorkspace = meta.story({
	args: { state: ready({ goals: [EVERYWHERE] }) },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("combobox", { name: `Workspaces that use ${EVERYWHERE.words}` }),
		);
		await userEvent.click(await screen.findByRole("option", { name: "Only Acme" }));
		await expect(args.onChange).toHaveBeenCalledWith(EVERYWHERE, { everywhere: false });
	},
});

/** A goal that names an outcome shows its name and has no choice of workspaces. */
export const OfAnOutcome = meta.story({
	args: { state: ready({ goals: [OUTCOME_GOAL] }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("listitem")).toHaveTextContent("Testing");
		await expect(canvas.getByRole("listitem")).toHaveTextContent("Only Acme");
		await expect(canvas.queryByRole("combobox", { name: /^Workspaces/u })).toBeNull();
	},
});

/** Two goals in the reader's own words each name the outcome that they are for. */
export const WordsForAnOutcome = meta.story({
	args: {
		state: ready({
			goals: [
				{ ...OUTCOME_GOAL, words: "Each fix of mine comes with a test." },
				{
					...OUTCOME_GOAL,
					id: "explain",
					words: "Every description of mine starts with the reason.",
					startedBy: "HEPHAESTUS",
					outcome: {
						key: "explain-your-changes",
						type: "LEARNING_OUTCOME",
						name: "Explain your changes",
					},
				},
			],
		}),
	},
	play: async ({ canvas }) => {
		const [first, second] = canvas.getAllByRole("listitem");
		await expect(first).toHaveTextContent("Competency: Testing");
		await expect(second).toHaveTextContent("Learning outcome: Explain your changes");
		await expect(second).toHaveTextContent("Hephaestus wrote this after you agreed.");
	},
});

export const OfADeletedWorkspace = meta.story({
	args: { state: ready({ goals: [OF_DELETED_WORKSPACE] }) },
});

export const Empty = meta.story({
	args: { state: ready({ goals: [] }) },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("list")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Add goal" }));
		await expect(args.onWrite).toHaveBeenCalledWith();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
	},
});

/** A change runs. No other change can start, and the changed control keeps the focus. */
export const Changing = meta.story({
	args: { state: ready({ pending: { id: GOAL.id, change: { everywhere: true } } }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: `Edit ${EVERYWHERE.words}` })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		const places = canvas.getByRole("combobox", { name: `Workspaces that use ${GOAL.words}` });
		await expect(places).toHaveAttribute("aria-busy", "true");
		await expect(places).toBeEnabled();
		await expect(
			canvas.getByRole("combobox", { name: `State of ${GOAL.words}` }),
		).not.toHaveAttribute("aria-busy");
	},
});

/** Hephaestus or another tab changed the goal first. The list shows what is saved. */
export const ChangedElsewhere = meta.story({
	args: { state: ready({ failed: { status: 409 } }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("This changed elsewhere");
	},
});
