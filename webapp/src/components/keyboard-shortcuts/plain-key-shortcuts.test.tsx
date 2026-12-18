import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { settle } from "@ui-sdk/core/testing";
import { afterEach, describe, expect, it, vi } from "vitest";

import { Dialog, DialogContent, DialogTitle } from "@/components/ui/dialog";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { setCharacterKeyShortcutsOn } from "@/lib/character-key-shortcuts";

import { type Command, commandList } from "@/lib/commands/command-list";
import { usePlainKeyShortcuts } from "@/lib/commands/use-plain-key-shortcuts";

const commands = commandList({
	workspaces: [{ displayName: "Acme", workspaceSlug: "acme" }],
	activeWorkspace: { workspaceSlug: "acme", practicesEnabled: true },
	isAdmin: false,
	isOwner: false,
	isAppAdmin: false,
	showConversation: true,
	returnTo: "/w/acme/teams",
});

function Shortcuts({ run }: { run: (command: Command) => void }) {
	usePlainKeyShortcuts(commands, run);
	return null;
}

function press(key: string, init: KeyboardEventInit = {}) {
	fireEvent.keyDown(document.activeElement ?? document.body, { key, ...init });
}

const ran = (run: ReturnType<typeof vi.fn<(command: Command) => void>>) =>
	run.mock.calls.map(([command]) => command.id);

afterEach(() => {
	cleanup();
	setCharacterKeyShortcutsOn(true);
	vi.restoreAllMocks();
});

describe("usePlainKeyShortcuts", () => {
	it("runs ? and G then a page's letter from the page", () => {
		const run = vi.fn<(command: Command) => void>();
		render(<Shortcuts run={run} />);
		press("?", { shiftKey: true });
		press("g");
		press("t");
		press("t");
		expect(ran(run)).toStrictEqual(["keyboard-shortcuts", "teams"]);
	});

	it("leaves a page's letter alone without G first, or once G has waited too long", () => {
		const now = vi.spyOn(performance, "now").mockReturnValue(1000);
		const run = vi.fn();
		render(<Shortcuts run={run} />);
		press("t");
		press("g");
		now.mockReturnValue(2600);
		press("t");
		expect(run).not.toHaveBeenCalled();
	});

	it("runs nothing while the person has turned them off", () => {
		setCharacterKeyShortcutsOn(false);
		const run = vi.fn();
		render(<Shortcuts run={run} />);
		press("?", { shiftKey: true });
		press("g");
		press("t");
		expect(run).not.toHaveBeenCalled();
	});

	it("pauses while a modal dialog is open", async () => {
		const run = vi.fn();
		render(
			<>
				<Shortcuts run={run} />
				<Dialog open>
					<DialogContent>
						<DialogTitle>Delete the team</DialogTitle>
					</DialogContent>
				</Dialog>
			</>,
		);
		await act(settle);
		press("?", { shiftKey: true });
		press("g");
		press("t");
		expect(run).not.toHaveBeenCalled();
	});

	it("leaves a letter to the open menu that holds focus", async () => {
		const run = vi.fn();
		render(
			<>
				<Shortcuts run={run} />
				<DropdownMenu open>
					<DropdownMenuTrigger>Actions</DropdownMenuTrigger>
					<DropdownMenuContent>
						<DropdownMenuItem>Go to the team</DropdownMenuItem>
						<DropdownMenuItem>Turn on reviews</DropdownMenuItem>
					</DropdownMenuContent>
				</DropdownMenu>
			</>,
		);
		await act(settle);
		screen.getByRole("menuitem", { name: "Go to the team" }).focus();
		press("g");
		press("t");
		expect(run).not.toHaveBeenCalled();
	});
});
