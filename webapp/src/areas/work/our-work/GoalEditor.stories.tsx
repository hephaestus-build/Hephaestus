import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { openConfirmByKeyboard } from "@/stories/confirm-by-keyboard";
import { expectDismissed } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import { GoalEditor } from "./GoalEditor";

const WORDS = "Write review comments that say why a change matters.";
const FIELD = "What do you want to get better at?";
const PLACE = "Use it in private answers in";
const GARDEN = { workspaceSlug: "garden", workspaceName: "Garden planner" };
const LIBRARY = { workspaceSlug: "library", workspaceName: "Library" };
/** The person is a member of two workspaces and has the first one open. */
const PLACES = { workspaces: [GARDEN, LIBRARY], openWorkspaceSlug: GARDEN.workspaceSlug };

const meta = preview.meta({
	component: GoalEditor,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", goal: { revision: 0 }, ...PLACES },
		onSave: fn(),
		onForget: fn(),
	},
});

/** No goal yet: the person writes one, and Save sends the words at revision 0 for the workspace that is open. */
export const Empty = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("combobox", { name: PLACE })).toHaveTextContent("Garden planner");
		await expect(canvas.queryByRole("button", { name: "Forget goal" })).toBeNull();
		const save = canvas.getByRole("button", { name: "Save goal" });
		await expect(save).toBeDisabled();
		await userEvent.type(canvas.getByRole("textbox", { name: FIELD }), `  ${WORDS}  `);
		await userEvent.click(save);
		await expect(args.onSave).toHaveBeenCalledWith(0, WORDS, "garden");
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
		await expect(canvas.getByText("We could not show your goal")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(args.state.status === "error" ? args.state.onRetry : undefined).toHaveBeenCalled();
	},
});

/** A saved goal shows its words. An edit saves at the revision that the page read. */
export const Saved = meta.story({
	args: {
		state: { status: "ready", goal: { revision: 3, words: WORDS, usedIn: GARDEN }, ...PLACES },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("combobox", { name: PLACE })).toHaveTextContent("Garden planner");
		await expect(
			canvas.getByText(/answers that used it stay in the conversation of their workspace/u),
		).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "Open the conversation in Garden planner" }),
		).toHaveAttribute("href", "/w/garden/conversation");
		const field = canvas.getByRole("textbox", { name: FIELD });
		await expect(field).toHaveValue(WORDS);
		const save = canvas.getByRole("button", { name: "Save changes" });
		await expect(save).toBeDisabled();
		await userEvent.click(field);
		await userEvent.paste(" Ask for an example first.");
		await userEvent.click(save);
		await expect(args.onSave).toHaveBeenCalledWith(
			3,
			`${WORDS} Ask for an example first.`,
			"garden",
		);
	},
});

export const CancelEdit = meta.story({
	args: {
		state: { status: "ready", goal: { revision: 3, words: WORDS, usedIn: GARDEN }, ...PLACES },
		onCancel: fn(),
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("textbox", { name: FIELD }), " Today.");
		await userEvent.click(canvas.getByRole("button", { name: "Cancel" }));
		await expect(args.onCancel).toHaveBeenCalledOnce();
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});

/** A goal from before answers used goals: no answer uses it until the person chooses a workspace and saves it. */
export const NotUsedYet = meta.story({
	args: {
		state: { status: "ready", goal: { revision: 3, words: WORDS }, ...PLACES },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByText("No answer uses your goal now. To use it, choose a workspace and save."),
		).toBeVisible();
		const save = canvas.getByRole("button", { name: "Save changes" });
		await expect(save).toBeDisabled();
		const place = canvas.getByRole("combobox", { name: PLACE });
		await expect(place).toHaveTextContent("No workspace");
		await userEvent.click(place);
		await userEvent.click(await screen.findByRole("option", { name: "Library" }));
		await userEvent.click(save);
		await expect(args.onSave).toHaveBeenCalledWith(3, WORDS, "library");
	},
});

/** The person takes the goal out of answers and keeps its words. */
export const TakeOutOfAnswers = meta.story({
	args: {
		state: { status: "ready", goal: { revision: 3, words: WORDS, usedIn: GARDEN }, ...PLACES },
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: PLACE }));
		await userEvent.click(await screen.findByRole("option", { name: "No workspace" }));
		await userEvent.click(canvas.getByRole("button", { name: "Save changes" }));
		await expect(args.onSave).toHaveBeenCalledWith(3, WORDS, undefined);
	},
});

/** The person left the workspace that used the goal and has no other: the page still says that no answer uses it. */
export const WorkspaceLeft = meta.story({
	args: {
		state: { status: "ready", goal: { revision: 3, words: WORDS }, workspaces: [] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/No answer uses your goal now/u)).toBeVisible();
		await expect(canvas.queryByRole("combobox", { name: PLACE })).toBeNull();
		await expect(
			canvas.getByText(/answers that used it stay in the conversation of their workspace/u),
		).toBeVisible();
	},
});

/** An account with no workspace keeps a goal, and has nowhere to use it. */
export const NoWorkspace = meta.story({
	args: {
		state: { status: "ready", goal: { revision: 0 }, workspaces: [] },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("combobox", { name: PLACE })).toBeNull();
		await expect(canvas.getByText(/when you are in an active workspace/u)).toBeVisible();
		await userEvent.type(canvas.getByRole("textbox", { name: FIELD }), WORDS);
		await userEvent.click(canvas.getByRole("button", { name: "Save goal" }));
		await expect(args.onSave).toHaveBeenCalledWith(0, WORDS, undefined);
	},
});

/** The workspaces could not load: the person can still forget the goal, and cannot save it. */
export const WorkspacesFailed = meta.story({
	args: {
		state: {
			status: "ready",
			goal: { revision: 3, words: WORDS, usedIn: GARDEN },
			workspaces: [],
			workspacesFailed: { error: new Error("Network down"), pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByText("We could not load your workspaces, so you cannot save now"),
		).toBeVisible();
		await userEvent.type(canvas.getByRole("textbox", { name: FIELD }), " Today.");
		await expect(canvas.getByRole("button", { name: "Save changes" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Forget goal" })).toBeEnabled();
	},
});

export const Saving = meta.story({
	args: {
		state: {
			status: "ready",
			goal: { revision: 3, words: WORDS, usedIn: GARDEN },
			...PLACES,
			pending: "save",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Saving…" })).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: FIELD })).toHaveAttribute("readonly");
	},
});

/** Forget asks first, says that it cannot be undone, and names the way back. */
export const ConfirmForget = meta.story({
	args: {
		state: { status: "ready", goal: { revision: 3, words: WORDS, usedIn: GARDEN }, ...PLACES },
	},
	play: async ({ args, canvas, userEvent }) => {
		const opener = canvas.getByRole("button", { name: "Forget goal" });
		const dialog = await openConfirmByKeyboard(opener, "Forget your goal?");
		await expect(dialog).toHaveTextContent("You cannot undo this.");
		await expect(dialog).toHaveTextContent(
			"Answers that already used it stay in your conversation.",
		);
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
	args: {
		state: {
			status: "ready",
			goal: { revision: 3, words: WORDS, usedIn: GARDEN },
			...PLACES,
			pending: "forget",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Forgetting…" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Save changes" })).toBeDisabled();
	},
});

/** After Forget the words are gone, and the way back is to write a new goal. */
export const Forgotten = meta.story({
	args: { state: { status: "ready", goal: { revision: 4 }, ...PLACES } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("You forgot your goal")).toBeVisible();
		await expect(canvas.getByText(/Answers that used it stay in your conversation/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Forget goal" })).toBeNull();
		const field = canvas.getByRole("textbox", { name: FIELD });
		await expect(field).toHaveValue("");
		await userEvent.type(field, WORDS);
		await userEvent.click(canvas.getByRole("button", { name: "Save goal" }));
		await expect(args.onSave).toHaveBeenCalledWith(4, WORDS, "garden");
	},
});

/** A write at an old revision was refused, and the page reloaded the goal that changed elsewhere. */
export const Stale = meta.story({
	args: {
		state: {
			status: "ready",
			goal: {
				revision: 5,
				words: "Ask one question before I suggest a change.",
				usedIn: GARDEN,
			},
			...PLACES,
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
			...PLACES,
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
			goal: { revision: 3, words: WORDS, usedIn: GARDEN },
			...PLACES,
			failed: { action: "forget", error: new Error("Network down") },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not forget your goal")).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: FIELD })).toHaveValue(WORDS);
	},
});

export const Dark = meta.story({
	args: {
		state: { status: "ready", goal: { revision: 3, words: WORDS, usedIn: GARDEN }, ...PLACES },
	},
	globals: { theme: "dark" },
});

export const Reflow = meta.story({
	args: {
		state: { status: "ready", goal: { revision: 3, words: WORDS, usedIn: GARDEN }, ...PLACES },
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
