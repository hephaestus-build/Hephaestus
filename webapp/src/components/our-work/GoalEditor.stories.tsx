import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, fn, screen, within } from "storybook/test";

import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import { GoalEditor } from "./GoalEditor";

const WORDS = "Write review comments that say why a change matters.";
const FIELD = "What do you want to get better at?";

const meta = {
	component: GoalEditor,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: { status: "ready", goal: { revision: 0 } },
		onSave: fn(),
		onForget: fn(),
	},
} satisfies Meta<typeof GoalEditor>;

export default meta;
type Story = StoryObj<typeof meta>;

/** No goal yet: the person writes one, and Save sends the words at revision 0. */
export const Empty: Story = {
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: "Forget goal" })).toBeNull();
		const save = canvas.getByRole("button", { name: "Save goal" });
		await expect(save).toBeDisabled();
		await userEvent.type(canvas.getByRole("textbox", { name: FIELD }), `  ${WORDS}  `);
		await userEvent.click(save);
		await expect(args.onSave).toHaveBeenCalledWith(0, WORDS);
	},
};

export const Loading: Story = {
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("textbox")).toBeNull();
	},
};

export const Failed: Story = {
	args: { state: { status: "error", error: new Error("Network down"), onRetry: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load your goal")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(args.state.status === "error" ? args.state.onRetry : undefined).toHaveBeenCalled();
	},
};

/** A saved goal shows its words. An edit saves at the revision that the page read. */
export const Saved: Story = {
	args: { state: { status: "ready", goal: { revision: 3, words: WORDS } } },
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: FIELD });
		await expect(field).toHaveValue(WORDS);
		const save = canvas.getByRole("button", { name: "Save changes" });
		await expect(save).toBeDisabled();
		await userEvent.type(field, " Ask for an example first.");
		await userEvent.click(save);
		await expect(args.onSave).toHaveBeenCalledWith(3, `${WORDS} Ask for an example first.`);
	},
};

export const Saving: Story = {
	args: { state: { status: "ready", goal: { revision: 3, words: WORDS }, pending: "save" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Saving…" })).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: FIELD })).toHaveAttribute("readonly");
	},
};

/** Forget asks first, says that it cannot be undone, and names the way back. */
export const ConfirmForget: Story = {
	args: { state: { status: "ready", goal: { revision: 3, words: WORDS } } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Forget goal" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Forget your goal?" });
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveTextContent("You cannot undo this.");
		await expect(dialog).toHaveTextContent("To set a goal again, write a new one.");
		await userEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
		await expectDismissed("alertdialog");
		await expect(args.onForget).not.toHaveBeenCalled();

		await userEvent.click(canvas.getByRole("button", { name: "Forget goal" }));
		const again = await screen.findByRole("alertdialog", { name: "Forget your goal?" });
		await userEvent.click(within(again).getByRole("button", { name: "Forget goal" }));
		await expect(args.onForget).toHaveBeenCalledWith(3);
	},
};

export const Forgetting: Story = {
	args: { state: { status: "ready", goal: { revision: 3, words: WORDS }, pending: "forget" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Forgetting…" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Save changes" })).toBeDisabled();
	},
};

/** After Forget the words are gone, and the way back is to write a new goal. */
export const Forgotten: Story = {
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
};

/** A write at an old revision was refused, and the page reloaded the goal that changed elsewhere. */
export const Stale: Story = {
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
};

/** A failed write says which act failed, beside the form that still holds the words. */
export const SaveFailed: Story = {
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
};

export const ForgetFailed: Story = {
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
};

export const Dark: Story = {
	args: { state: { status: "ready", goal: { revision: 3, words: WORDS } } },
	globals: { theme: "dark" },
};

export const Reflow: Story = {
	args: { state: { status: "ready", goal: { revision: 3, words: WORDS } } },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
};
