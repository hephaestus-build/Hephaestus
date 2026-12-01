import type { Meta, StoryObj } from "@storybook/react-vite";
import { useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";

import { Button } from "@/components/ui/button";
import { type CommandListInputs, commandList } from "@/lib/commands/command-list";
import { shortcutSheet } from "@/lib/commands/shortcut-sheet";
import { usePlainKeyShortcuts } from "@/lib/commands/use-plain-key-shortcuts";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";

import { KeyboardShortcutsSheet, type KeyboardShortcutsSheetProps } from "./KeyboardShortcutsSheet";

const member: CommandListInputs = {
	workspaces: [
		{ displayName: "Acme", workspaceSlug: "acme" },
		{ displayName: "Globex", workspaceSlug: "globex" },
	],
	activeWorkspace: { workspaceSlug: "acme", practicesEnabled: true },
	isAdmin: false,
	isOwner: false,
	isAppAdmin: false,
	showConversation: true,
};
const memberCommands = commandList(member);

/**
 * Lists every shortcut that the reader can use, under the headings of the command palette. `?` opens
 * it from any page, and so does **Keyboard shortcuts** in the palette. It reads the reader's own
 * command list, so it names no page that their role cannot open.
 *
 * A Go to shortcut is two presses: G, then the page's letter. The list writes "then" between the two
 * key caps, so nobody presses them together.
 */
const meta = {
	component: KeyboardShortcutsSheet,
	args: { open: true, onOpenChange: fn(), groups: shortcutSheet(memberCommands), apple: false },
	render: (args) => (
		<Stateful initial={args.open}>
			{(open, setOpen) => (
				<KeyboardShortcutsSheet
					{...args}
					open={open}
					onOpenChange={(next) => {
						args.onOpenChange(next);
						setOpen(next);
					}}
				/>
			)}
		</Stateful>
	),
	tags: ["autodocs"],
} satisfies Meta<typeof KeyboardShortcutsSheet>;

export default meta;
type Story = StoryObj<typeof meta>;

async function sheet() {
	const dialog = await screen.findByRole("dialog", { name: "Keyboard shortcuts" });
	await expectSettledVisible(within(dialog).getByRole("heading", { name: "Keyboard shortcuts" }));
	return dialog;
}

/** The keys of a keyboard without Command keys: Ctrl, spelled out. */
export const Default: Story = {
	play: async () => {
		const dialog = await sheet();
		const headings = within(dialog)
			.getAllByRole("region")
			.map((region) => region.getAttribute("aria-labelledby"))
			.map((id) => (id === null ? null : document.getElementById(id)?.textContent));
		await expect(headings).toStrictEqual([
			"You",
			"Workspace",
			"Settings",
			"Actions",
			"While you write",
		]);
		const search = within(dialog).getByText("Search pages and actions").nextElementSibling;
		await expect(search).toHaveTextContent("Ctrl+K");
		const teams = within(dialog).getByText("Teams").nextElementSibling;
		await expect(teams).toHaveTextContent(/G\W*then\W*T/u);
	},
};

/** An Apple keyboard reads ⌘ where any other reads Ctrl. */
export const AppleKeys: Story = {
	args: { apple: true },
	play: async () => {
		const dialog = await sheet();
		await expect(
			within(dialog).getByText("Search pages and actions").nextElementSibling,
		).toHaveTextContent("⌘K");
		await expect(
			within(dialog).getByText("Send what you wrote").nextElementSibling,
		).toHaveTextContent("⌘↩");
	},
};

/** An admin gets no shortcut for an administration page, so the list matches a member's. */
export const Admin: Story = {
	args: {
		groups: shortcutSheet(
			commandList({ ...member, isAdmin: true, isOwner: true, isAppAdmin: true }),
		),
	},
	play: async () => {
		const dialog = await sheet();
		await expect(within(dialog).queryByText("Members")).toBeNull();
		await expect(within(dialog).queryByText("Instance administration")).toBeNull();
		await expect(within(dialog).getByText("Practice profile")).toBeVisible();
	},
};

/** A member whose workspace has no practice reviews and no conversation sees no shortcut for them. */
export const MemberWithoutPracticeReviews: Story = {
	args: {
		groups: shortcutSheet(
			commandList({
				...member,
				activeWorkspace: { workspaceSlug: "acme", practicesEnabled: false },
				showConversation: false,
			}),
		),
	},
	play: async () => {
		const dialog = await sheet();
		await expect(within(dialog).queryByText("Practice profile")).toBeNull();
		await expect(within(dialog).queryByText("Ask Hephaestus")).toBeNull();
		await expect(within(dialog).getByText("Activity")).toBeVisible();
	},
};

/** The `?` listener that the app shell mounts, wired to this sheet. */
function WithShortcutKeys(args: KeyboardShortcutsSheetProps) {
	const [open, setOpen] = useState(args.open);
	usePlainKeyShortcuts(memberCommands, (command) => {
		if (command.kind === "action" && command.action.type === "show-keyboard-shortcuts") {
			setOpen(true);
		}
	});
	return (
		<>
			<Button variant="outline">Somewhere on the page</Button>
			<KeyboardShortcutsSheet
				{...args}
				open={open}
				onOpenChange={(next) => {
					args.onOpenChange(next);
					setOpen(next);
				}}
			/>
		</>
	);
}

/** `?` opens the list from the page, and Escape closes it and puts focus back where it was. */
export const OpensWithQuestionMark: Story = {
	args: { open: false },
	render: (args) => <WithShortcutKeys {...args} />,
	play: async ({ args, canvas }) => {
		const origin = canvas.getByRole("button", { name: "Somewhere on the page" });
		origin.focus();
		await userEvent.keyboard("?");
		await sheet();

		await userEvent.keyboard("{Escape}");
		await expectDismissed();
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
		await waitFor(async () => expect(origin).toHaveFocus());
	},
};
