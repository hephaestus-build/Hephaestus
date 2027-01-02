import preview from "#.storybook/preview";

import { expect, fn, userEvent } from "storybook/test";

import { PracticeGuide } from "./PracticeGuide";

const summary = "When you change behavior, add a test that would fail if the behavior broke.";
const page = (
	<p className="max-w-2xl text-sm">Ask what would annoy someone if it stopped working.</p>
);

const meta = preview.meta({
	component: PracticeGuide,
	args: { state: { status: "ready", entry: { summary, page } } },
	// A discriminated union renders as a free-text box, which cannot produce a valid value.
	argTypes: { state: { control: false } },
});

export const Default = meta.story();

/** A practice that no Workflow reviews says so first. */
export const WithNote = meta.story({
	args: { note: "This practice offers guidance without automated review." },
});

export const WithoutPage = meta.story({
	args: { state: { status: "ready", entry: { summary } } },
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

/** Learning has no practice with this key, so nothing is said about it and nothing can be tried again. */
export const Missing = meta.story({
	args: { ...WithNote.input.args, state: { status: "ready" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Learning has no guide for this practice\./u)).toBeVisible();
		await expect(canvas.queryByText(/without automated review/u)).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", pending: false, error: new Error("Unavailable"), onRetry: fn() },
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state.status !== "error") {
			throw new Error("This story renders the error state.");
		}
		await expect(args.state.onRetry).toHaveBeenCalledOnce();
	},
});
