import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { NOT_PUBLISHED } from "@/stories/legal-texts";

import { OperatorText } from "./OperatorText";

const meta = preview.meta({
	component: OperatorText,
	parameters: { layout: "padded" },
	args: {
		page: "privacy",
		reader: "member",
		state: NOT_PUBLISHED,
		children: <p>Ask whoever shared this address with you.</p>,
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The privacy notice is unavailable on this server."),
		).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadFailed = meta.story({
	args: { state: { status: "error", onRetry: fn(), pending: false } },
	play: async ({ args, canvas }) => {
		if (args.state.status !== "error") {
			throw new Error("story misconfigured");
		}
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.state.onRetry).toHaveBeenCalledOnce();
	},
});

export const Retrying = meta.story({
	args: { state: { status: "error", onRetry: fn(), pending: true } },
});

export const NotPublishedAdmin = meta.story({ args: { reader: "instance-admin" } });
