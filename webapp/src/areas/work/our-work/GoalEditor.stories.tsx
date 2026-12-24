import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { openConfirmByKeyboard } from "@/stories/confirm-by-keyboard";
import { expectDismissed } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import { GoalEditor } from "./GoalEditor";

const WORDS = "Write review comments that say why a change matters.";
const FIELD = "What do you want to get better at?";

const meta = preview.meta({
	component: GoalEditor,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: { status: "ready", goal: { revision: 0 } },
		onSave: fn(),
		onForget: fn(),
	},
});

/** No goal yet: the person writes one, and Save sends the words at revision 0. */
export const Empty = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/does not use it in answers or reviews yet/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Forget goal" })).toBeNull();
		const save = canvas.getByRole("button", { name: "Save goal" });
		await expect(save).toBeDisabled();
		await userEvent.type(canvas.getByRole("textbox", { name: FIELD }), `  ${WORDS}  `);
		await userEvent.click(save);
		await expect(args.onSave).toHaveBeenCalledWith(0, WORDS);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("textbox")).toBeNull();
	},
});

export const Failed = meta.story({
	args: {
		state: { pending: false, status: "error", error: new Error("Network down"), onRetry: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load your goal")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(args.state.status === "error" ? args.state.onRetry : undefined).toHaveBeenCalled();
	},
});

/** A saved goal shows its words. An edit saves at the revision that the page read. */
export const Saved = meta.story({
	args: { state: { status: "ready", goal: { revision: 3, words: WORDS } } },
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: FIELD });
		await expect(field).toHaveValue(WORDS);
		const save = canvas.getByRole("button", { name: "Save changes" });
		await expect(save).toBeDisabled();
		await userEvent.click(field);
		await userEvent.paste(" Ask for an example first.");
		await userEvent.click(save);
		await expect(args.onSave).toHaveBeenCalledWith(3, `${WORDS} Ask for an example first.`);
	},
});

export const Saving = meta.story({
	args: { state: { status: "ready", goal: { revision: 3, words: WORDS }, pending: "save" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Saving…" })).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: FIELD })).toHaveAttribute("readonly");
	},
});

/** Forget asks first, says that it cannot be undone, and names the way back. */
export const ConfirmForget = meta.story({
	args: { state: { status: "ready", goal: { revision: 3, words: WORDS } } },
	play: async ({ args, canvas, userEvent }) => {
		const opener = canvas.getByRole("button", { name: "Forget goal" });
		const dialog = await openConfirmByKeyboard(opener, "Forget your goal?");
		await expect(dialog).toHaveTextContent("You cannot undo this.");
		await expect(dialog).toHaveTextContent("To set a goal again, write a new one.");
		await expect(args.onForget).not.toHaveBeenCalled();

		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Forget goal" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expectDismissed("alertdialog");
		await expect(args.onForget).toHaveBeenCalledWith(3);
		await expect(opener).toHaveFocus();
	},
});

export const Forgetting = meta.story({
	args: { state: { status: "ready", goal: { revision: 3, words: WORDS }, pending: "forget" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Forgetting…" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Save changes" })).toBeDisabled();
	},
});

/** After Forget the words are gone, and the way back is to write a new goal. */
export const Forgotten = meta.story({
	args: { state: { status: "ready", goal: { revision: 4 } } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("You forgot your goal")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Forget goal" })).toBeNull();
		const field = canvas.getByRole("textbox", { name: FIELD });
		await expect(field).toHaveValue("");
		await userEvent.type(field, WORDS);
		await userEvent.click(canvas.getByRole("button", { name: "Save goal" }));
		await expect(args.onSave).toHaveBeenCalledWith(4, WORDS);
	},
});

/** A write at an old revision was refused, and the page reloaded the goal that changed elsewhere. */
export const Stale = meta.story({
	args: {
		state: {
			status: "ready",
			goal: { revision: 5, words: "Ask one question before I suggest a change." },
			stale: true,
		},
	},
	play: async ({ canvas }) => {
		const alert = canvas.getByRole("alert");
		await expect(alert).toHaveTextContent("Your goal changed elsewhere");
		await expect(alert).toHaveTextContent("Hephaestus did not apply your change.");
		await expect(canvas.getByRole("textbox", { name: FIELD })).toHaveValue(
			"Ask one question before I suggest a change.",
		);
	},
});

/** A failed write says which act failed, beside the form that still holds the words. */
export const SaveFailed = meta.story({
	args: {
		state: {
			status: "ready",
			goal: { revision: 0 },
			failed: { action: "save", error: new Error("Network down") },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not save your goal")).toBeVisible();
	},
});

export const ForgetFailed = meta.story({
	args: {
		state: {
			status: "ready",
			goal: { revision: 3, words: WORDS },
			failed: { action: "forget", error: new Error("Network down") },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not forget your goal")).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: FIELD })).toHaveValue(WORDS);
	},
});

export const Dark = meta.story({
	args: { state: { status: "ready", goal: { revision: 3, words: WORDS } } },
	globals: { theme: "dark" },
});

export const Reflow = meta.story({
	args: { state: { status: "ready", goal: { revision: 3, words: WORDS } } },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
