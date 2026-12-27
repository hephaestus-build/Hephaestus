import { useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { modalDocs } from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	setCharacterKeyShortcutsOn,
	useCharacterKeyShortcutsOn,
} from "@/lib/character-key-shortcuts";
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
 *
 * The switch below the list turns `?` and G then a letter off, for a person whose speech input or hands
 * press them by accident (WCAG 2.2 SC 2.1.4). While they are off, the list still names them and marks
 * them off. The shortcuts with Ctrl or ⌘ stay on, so Search still opens this sheet.
 */
const meta = preview.meta({
	component: KeyboardShortcutsSheet,
	args: {
		open: true,
		onOpenChange: fn(),
		groups: shortcutSheet(memberCommands),
		apple: false,
		characterKeysOn: true,
		onCharacterKeysOnChange: fn(),
	},
	render: (args) => (
		<Stateful initial={args.open}>
			{(open, setOpen) => (
				<Stateful initial={args.characterKeysOn}>
					{(characterKeysOn, setCharacterKeysOn) => (
						<KeyboardShortcutsSheet
							{...args}
							open={open}
							onOpenChange={(next) => {
								args.onOpenChange(next);
								setOpen(next);
							}}
							characterKeysOn={characterKeysOn}
							onCharacterKeysOnChange={(next) => {
								args.onCharacterKeysOnChange(next);
								setCharacterKeysOn(next);
							}}
						/>
					)}
				</Stateful>
			)}
		</Stateful>
	),
	// The stories with the `?` listener use the stored choice, so each starts from the default.
	beforeEach: () => {
		setCharacterKeyShortcutsOn(true);
		return () => setCharacterKeyShortcutsOn(true);
	},
	parameters: { docs: modalDocs },
	tags: ["autodocs"],
});

const OFF_HINT = /Letters and the question mark are off/u;

function characterKeysSwitch(dialog: HTMLElement) {
	return within(dialog).getByRole("switch", { name: "Character key shortcuts" });
}

async function sheet() {
	const dialog = await screen.findByRole("dialog", { name: "Keyboard shortcuts" });
	await expectSettledVisible(within(dialog).getByRole("heading", { name: "Keyboard shortcuts" }));
	return dialog;
}

/** The keys of a keyboard without Command keys: Ctrl, spelled out. */
export const Default = meta.story({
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
});

/** An Apple keyboard reads ⌘ where any other reads Ctrl. */
export const AppleKeys = meta.story({
	args: { apple: true },
	play: async () => {
		const dialog = await sheet();
		await expect(
			within(dialog).getByText("Search pages and actions").nextElementSibling,
		).toHaveTextContent("⌘K");
		await expect(
			within(dialog).getByText("Send a message to Hephaestus").nextElementSibling,
		).toHaveTextContent("↩");
		await expect(
			within(dialog).getByText("Send on a touch screen, or send feedback").nextElementSibling,
		).toHaveTextContent("⌘↩");
	},
});

/** An admin gets no shortcut for an administration page, so the list matches a member's. */
export const Admin = meta.story({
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
});

/** A member whose workspace has no practice reviews and no conversation sees no shortcut for them. */
export const MemberWithoutPracticeReviews = meta.story({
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
});

/**
 * The switch turns the character key shortcuts off. The list keeps them and marks each one off; the
 * shortcuts with Ctrl stay as they were.
 */
export const TurnCharacterKeysOff = meta.story({
	play: async ({ args }) => {
		const dialog = await sheet();
		const toggle = characterKeysSwitch(dialog);
		await expect(toggle).toBeChecked();
		await expect(toggle).toHaveAccessibleDescription(/Ctrl\+K\W* always opens Search/u);
		await expect(within(dialog).queryByText(OFF_HINT)).toBeNull();

		await userEvent.click(toggle);
		await expect(args.onCharacterKeysOnChange).toHaveBeenCalledWith(false);
		await expect(toggle).not.toBeChecked();
		await expect(within(dialog).getByText(OFF_HINT)).toBeVisible();
		await expect(within(dialog).getByText("Teams").nextElementSibling).toHaveTextContent(
			/G\W*then\W*T\W*\(off\)/u,
		);
		await expect(
			within(dialog).getByText("Search pages and actions").nextElementSibling,
		).not.toHaveTextContent("off");
	},
});

/** Off, as a person who turned them off finds the sheet again. The switch turns them back on. */
export const CharacterKeysOff = meta.story({
	args: { characterKeysOn: false },
	play: async ({ args }) => {
		const dialog = await sheet();
		const toggle = characterKeysSwitch(dialog);
		await expect(toggle).not.toBeChecked();
		await expect(within(dialog).getByText(OFF_HINT)).toBeVisible();
		await expect(
			within(dialog).getByText("Keyboard shortcuts", { selector: "dt" }).nextElementSibling,
		).toHaveTextContent("(off)");
		// Enter belongs to the composer, not to the character key setting.
		await expect(
			within(dialog).getByText("Send a message to Hephaestus").nextElementSibling,
		).toHaveTextContent(/^\W*Enter\W*$/u);

		await userEvent.click(toggle);
		await expect(args.onCharacterKeysOnChange).toHaveBeenCalledWith(true);
		await expect(toggle).toBeChecked();
		await expect(within(dialog).queryByText(OFF_HINT)).toBeNull();
		await expect(within(dialog).queryByText("(off)")).toBeNull();
	},
});

/** The `?` listener that the app shell mounts, wired to this sheet. */
function WithShortcutKeys(args: KeyboardShortcutsSheetProps) {
	const [open, setOpen] = useState(args.open);
	const characterKeysOn = useCharacterKeyShortcutsOn();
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
				characterKeysOn={characterKeysOn}
				onCharacterKeysOnChange={setCharacterKeyShortcutsOn}
			/>
		</>
	);
}

/** `?` opens the list from the page, and Escape closes it and puts focus back where it was. */
export const OpensWithQuestionMark = meta.story({
	args: { open: false },
	render: (args) => <WithShortcutKeys {...args} />,
	play: async ({ args, canvas }) => {
		const origin = canvas.getByRole("button", { name: "Somewhere on the page" });
		origin.focus();
		await userEvent.keyboard("?");
		const dialog = await sheet();
		// It opens on the list, so a Space meant to scroll never flips the switch below it.
		await waitFor(async () => expect(dialog.contains(document.activeElement)).toBe(true));
		await expect(characterKeysSwitch(dialog)).not.toHaveFocus();

		await userEvent.keyboard("{Escape}");
		await expectDismissed();
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
		await waitFor(async () => expect(origin).toHaveFocus());
	},
});

/** Turned off in the sheet, `?` from the page does nothing. Turned back on, it opens the sheet again. */
export const QuestionMarkWhileOff = meta.story({
	args: { open: false },
	render: (args) => <WithShortcutKeys {...args} />,
	play: async ({ canvas }) => {
		const origin = canvas.getByRole("button", { name: "Somewhere on the page" });
		origin.focus();
		await userEvent.keyboard("?");
		await userEvent.click(characterKeysSwitch(await sheet()));
		await userEvent.keyboard("{Escape}");
		await expectDismissed();

		origin.focus();
		await userEvent.keyboard("?");
		await expect(screen.queryByRole("dialog", { name: "Keyboard shortcuts" })).toBeNull();

		setCharacterKeyShortcutsOn(true);
		await userEvent.keyboard("?");
		await expect(characterKeysSwitch(await sheet())).toBeChecked();
	},
});
