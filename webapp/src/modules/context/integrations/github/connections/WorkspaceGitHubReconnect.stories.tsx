import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import { WorkspaceGitHubReconnect } from "./WorkspaceGitHubReconnect";

const meta = preview.meta({
	component: WorkspaceGitHubReconnect,
	parameters: { layout: "padded" },
	args: {
		reference: exampleReference({
			provider: "GITHUB",
			kind: "tool",
			title: "GitHub",
			id: "7",
			host: "github.com",
		}),
		onReconnect: fn(),
		pending: false,
	},
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByText(/on the GitHub account/u)).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Reconnect GitHub" }));
		await expect(args.onReconnect).toHaveBeenCalledOnce();
	},
});

export const Opening = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Opening GitHub…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** Without a GitHub App on this instance, there is nothing to press. The card names who can help. */
export const NotSetUp = meta.story({
	args: { onReconnect: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/ask your instance operator/iu)).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

export const VerifiedAccount = meta.story({
	args: {
		reference: exampleReference({
			provider: "GITHUB",
			kind: "tool",
			id: "7",
			title: "GitHub",
			host: "code.example.org",
			place: exampleReference({
				provider: "GITHUB",
				kind: "account",
				id: "8",
				nativeLabel: "acme",
			}),
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("acme")).toBeVisible();
	},
});
