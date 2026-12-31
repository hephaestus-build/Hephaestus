import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import type { MentorProfile } from "@/api/types.gen";

import { MentorProfileSettings, type MentorProfileState } from "./MentorProfileSettings";

const goal = {
	id: "goal",
	revision: 3,
	words: "Write review comments that say why a change matters.",
	startedBy: "PERSON",
	state: "ACTIVE",
} as const;
const profile: MentorProfile = {
	goals: [
		goal,
		{ ...goal, id: "agreed", words: "Keep one topic in each change.", startedBy: "MENTOR" },
		{ ...goal, id: "reached", words: "Explain each test I add.", state: "REACHED" },
	],
	preferences: [
		{ id: "always", words: "Ask me a question before you give me the answer." },
		{ id: "one", onKind: "practice", onId: "tests", words: "Tell me only what is missing." },
	],
	note: { id: "note", revision: 1, text: "I am new to this language, but I know databases well." },
};
const ready = (part: Partial<Extract<MentorProfileState, { status: "ready" }>>) =>
	({ status: "ready", profile, failed: null, ...part }) satisfies MentorProfileState;

const meta = preview.meta({
	component: MentorProfileSettings,
	parameters: { layout: "padded" },
	args: { state: ready({}), onWrite: fn(), onRemove: fn(), onGoalState: fn() },
});

/** Goals, preferences and a note. A person changes the state of a goal in its row. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: "Add preference" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Add note" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: `Edit ${goal.words}` }));
		await expect(args.onWrite).toHaveBeenCalledWith({ kind: "goal", saved: goal });
		await userEvent.click(canvas.getByRole("button", { name: "Delete your note" }));
		await expect(args.onRemove).toHaveBeenCalledWith({ kind: "note", saved: profile.note });
		await userEvent.click(canvas.getByRole("combobox", { name: `State of ${goal.words}` }));
		await userEvent.click(await screen.findByRole("option", { name: "Not in use" }));
		await expect(args.onGoalState).toHaveBeenCalledWith(goal, "ENDED");
	},
});

/** The person has written nothing yet. */
export const Empty = meta.story({
	args: { state: ready({ profile: { goals: [], preferences: [] } }) },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("list")).toBeNull();
		for (const [name, kind] of [
			["Add goal", "goal"],
			["Add preference", "preference"],
			["Add note", "note"],
		] as const) {
			await userEvent.click(canvas.getByRole("button", { name }));
			await expect(args.onWrite).toHaveBeenLastCalledWith({ kind });
		}
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
	},
});

/** A change runs. No other change can start. */
export const Changing = meta.story({
	args: { state: ready({ pendingId: "goal" }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Edit your note" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** Hephaestus or another tab changed the goal first. The page shows what is saved. */
export const ChangedElsewhere = meta.story({
	args: { state: ready({ failed: { status: 409 } }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("This changed elsewhere");
	},
});

export const ChangeFailed = meta.story({
	args: { state: ready({ failed: { status: 500 } }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not apply your change");
	},
});
