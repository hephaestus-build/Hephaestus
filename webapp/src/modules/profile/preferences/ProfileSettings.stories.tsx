import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import type { Profile } from "@/api/types.gen";

import { ProfileSettings, type ProfileState } from "./ProfileSettings";

const profile: Profile = {
	preferences: [
		{ id: "always", words: "Ask me a question before you give me the answer." },
		{ id: "one", onKind: "practice", onId: "tests", words: "Tell me only what is missing." },
	],
	note: { id: "note", revision: 1, text: "I am new to this language, but I know databases well." },
};
const ready = (part: Partial<Extract<ProfileState, { status: "ready" }>>) =>
	({ status: "ready", profile, failed: null, ...part }) satisfies ProfileState;

const meta = preview.meta({
	component: ProfileSettings,
	parameters: { layout: "padded" },
	args: { state: ready({}), onWrite: fn(), onRemove: fn() },
});

/** Preferences and a note. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: "Add preference" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Add note" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Delete your note" }));
		await expect(args.onRemove).toHaveBeenCalledWith({ kind: "note", saved: profile.note });
	},
});

/** The person has written nothing yet. */
export const Empty = meta.story({
	args: { state: ready({ profile: { preferences: [] } }) },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("list")).toBeNull();
		for (const [name, kind] of [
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
	args: { state: ready({ pendingId: "note" }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Edit your note" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** Another tab changed the note first. The page shows what is saved. */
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
