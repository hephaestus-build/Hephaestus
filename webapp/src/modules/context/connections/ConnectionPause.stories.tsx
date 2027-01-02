import { type ComponentProps, useState } from "react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { expectPendingKeepsFocus, standInRequest } from "@/stories/confirm-by-keyboard";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";

import { ConnectionPause } from "./ConnectionPause";

const meta = preview.meta({
	component: ConnectionPause,
	parameters: { layout: "padded" },
	args: {
		name: "GitHub",
		state: { status: "ready" },
		pending: false,
		onPause: fn(),
		onResume: fn(),
	},
});

const PAUSED = {
	status: "ready",
	pause: { since: daysBefore(2), by: "Ada Lovelace" },
} as const;

export const Running = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/can still take back its own comments/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Pause GitHub" }));
		await expect(args.onPause).toHaveBeenCalledOnce();
		await expect(args.onResume).not.toHaveBeenCalled();
	},
});

/** Since when and by whom, so that another admin knows whom to ask. */
export const Paused = meta.story({
	args: { state: PAUSED },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/by Ada Lovelace$/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Resume GitHub" }));
		await expect(args.onResume).toHaveBeenCalledOnce();
		await expect(args.onPause).not.toHaveBeenCalled();
	},
});

/** The account of the admin was erased. The pause stays. */
export const PausedByAnErasedAccount = meta.story({
	args: { state: { status: "ready", pause: { since: daysBefore(40) } } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/ by /u)).not.toBeInTheDocument();
		await expect(canvas.getByRole("button", { name: "Resume GitHub" })).toBeVisible();
	},
});

export const Pausing = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Pausing…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Resuming = meta.story({
	args: { state: PAUSED, pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Resuming…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

function PauseThatEnds(props: ComponentProps<typeof ConnectionPause>) {
	const [paused, setPaused] = useState(false);
	const [pending, setPending] = useState(false);
	const change = async (next: boolean) => {
		setPending(true);
		await standInRequest();
		setPaused(next);
		setPending(false);
	};
	return (
		<ConnectionPause
			{...props}
			state={paused ? PAUSED : { status: "ready" }}
			pending={pending}
			onPause={() => {
				void change(true);
			}}
			onResume={() => {
				void change(false);
			}}
		/>
	);
}

/** The button keeps the focus through the pause and the resume. */
export const PauseAndResumeByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => <PauseThatEnds {...args} />,
	play: async ({ canvas, canvasElement, userEvent }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Pause GitHub" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expectPendingKeepsFocus(canvasElement, "Pausing…");
		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: "Resume GitHub" })).toHaveFocus(),
		);
		await userEvent.keyboard("{Enter}");
		await expectPendingKeepsFocus(canvasElement, "Resuming…");
		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: "Pause GitHub" })).toHaveFocus(),
		);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Pause GitHub" })).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

export const LoadFailed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByText("We could not check whether the connection is paused"),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { state: PAUSED },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Resume GitHub" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
