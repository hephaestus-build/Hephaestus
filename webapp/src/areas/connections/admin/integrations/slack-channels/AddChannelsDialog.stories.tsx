import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { DialogExample } from "@/stories/DialogExample";
import { expectSettledVisible } from "@/stories/overlay";

import { AddChannelsDialog } from "./AddChannelsDialog";

/**
 * The channels that the app can see and the connection does not include. The dialog is in a
 * portal, so the plays query the document.
 */
const meta = preview.meta({
	component: AddChannelsDialog,
	render: (args) => (
		<DialogExample onOpenChange={args.onOpenChange}>
			{({ open, onOpenChange }) => (
				<AddChannelsDialog {...args} open={open && args.open} onOpenChange={onOpenChange} />
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		open: true,
		candidates: {
			status: "ready",
			items: [
				{ nativeId: "C0DESIGN", name: "design" },
				{ nativeId: "G0MENTORS", name: "mentors" },
			],
		},
		privateIds: new Set(["G0MENTORS"]),
		onOpenChange: fn(),
		onInclude: fn(async (nativeIds: readonly string[]) =>
			nativeIds.map((nativeId) => ({ nativeId })),
		),
	},
});

export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(dialog.getByRole("option", { name: "design" }));
		await userEvent.click(dialog.getByRole("option", { name: "design" }));
		await userEvent.click(dialog.getByRole("button", { name: "Add 1 channel" }));
		await expect(args.onInclude).toHaveBeenCalledWith(["C0DESIGN"]);
	},
});

export const Loading = meta.story({ args: { candidates: { status: "loading" } } });

export const LoadFailed = meta.story({
	args: {
		candidates: {
			status: "error",
			error: { status: 503, title: "Service Unavailable" },
			pending: false,
			onRetry: fn(),
		},
	},
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(await dialog.findByText("Couldn’t load channels from Slack"));
	},
});

/** A private channel shows only after someone invites the app to it. */
export const NothingToAdd = meta.story({
	args: { candidates: { status: "ready", items: [] } },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expectSettledVisible(dialog.getByText("No channels to add"));
	},
});

/** A refused channel stays selected under the server's reason. */
export const Refused = meta.story({
	args: {
		onInclude: fn(async (nativeIds: readonly string[]) =>
			nativeIds.map((nativeId) => ({ nativeId, refusal: "This channel cannot be included now." })),
		),
	},
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("option", { name: "design" }));
		await userEvent.click(dialog.getByRole("button", { name: "Add 1 channel" }));
		await expectSettledVisible(
			await dialog.findByText("design: This channel cannot be included now."),
		);
	},
});
