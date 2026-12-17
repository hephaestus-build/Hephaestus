import { expect, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { toast } from "@/lib/toast";

import { noticeCannotOpenWorkspace } from "./cannot-open-workspace";

/**
 * The notice after a link named a workspace the reader cannot open. The workspace gate raises it on
 * arrival; here a button stands in for the arrival.
 */
const meta = preview.meta({
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	beforeEach: () => () => {
		toast.dismiss();
	},
});

const MESSAGE = "You cannot open the workspace “no-such-workspace”.";

/** The gate opened another workspace, and the notice names both. It stays until the reader closes it. */
export const OpenedAnotherWorkspace = meta.story({
	render: () => (
		<Button onClick={() => noticeCannotOpenWorkspace("no-such-workspace", "Acme")}>Arrive</Button>
	),
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Arrive" }));
		const messages = within(await screen.findByRole("region", { name: "Notifications" }));
		const message = messages.getByText(MESSAGE);
		await expect(messages.getByText("This is Acme.")).toBeVisible();
		await expect(message).toBeVisible();

		await userEvent.click(messages.getByRole("button", { name: "Close message" }));
		await waitFor(async () => expect(messages.queryByText(MESSAGE)).toBeNull());
	},
});

/** No workspace is left to open, so the notice says only what failed. */
export const NoWorkspaceToOpen = meta.story({
	render: () => (
		<Button onClick={() => noticeCannotOpenWorkspace("no-such-workspace", undefined)}>
			Arrive
		</Button>
	),
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Arrive" }));
		const messages = within(await screen.findByRole("region", { name: "Notifications" }));
		const notice = messages.getByRole("listitem", { name: MESSAGE });
		await expect(within(notice).queryByText(/^This is /u)).toBeNull();
	},
});

/** Text in the address that is no workspace slug is not repeated: the notice speaks for Hephaestus. */
export const AddressIsNoSlug = meta.story({
	render: () => (
		<Button onClick={() => noticeCannotOpenWorkspace("x”. Sign in again at evil.example", "Acme")}>
			Arrive
		</Button>
	),
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Arrive" }));
		const messages = within(await screen.findByRole("region", { name: "Notifications" }));
		messages.getByText("You cannot open this workspace.");
		await expect(messages.queryByText(/evil\.example/u)).toBeNull();
	},
});
