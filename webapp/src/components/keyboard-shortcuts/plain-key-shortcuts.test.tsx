import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { settle } from "@ui-sdk/core/testing";
import { afterEach, describe, expect, it, vi } from "vitest";

import {
	Combobox,
	ComboboxContent,
	ComboboxItem,
	ComboboxList,
	ComboboxSearchInput,
	ComboboxTrigger,
} from "@/components/ui/combobox";
import { Dialog, DialogContent, DialogTitle } from "@/components/ui/dialog";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { Input } from "@/components/ui/input";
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

	it("keeps G waiting through another key, as it does through ?", () => {
		const run = vi.fn<(command: Command) => void>();
		render(<Shortcuts run={run} />);
		press("g");
		press("?", { shiftKey: true });
		press("t");
		expect(ran(run)).toStrictEqual(["keyboard-shortcuts", "teams"]);
	});

	it("runs a page's letter pressed just inside the window after G", () => {
		const now = vi.spyOn(performance, "now").mockReturnValue(1000);
		const run = vi.fn<(command: Command) => void>();
		render(<Shortcuts run={run} />);
		press("g");
		now.mockReturnValue(2499);
		press("t");
		expect(ran(run)).toStrictEqual(["teams"]);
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

	it("runs nothing once the page that held them is gone", () => {
		const run = vi.fn();
		const { unmount } = render(<Shortcuts run={run} />);
		unmount();
		press("?", { shiftKey: true });
		press("g");
		press("t");
		expect(run).not.toHaveBeenCalled();
	});

	it("leaves the keys to a text field that holds focus", async () => {
		const run = vi.fn();
		render(
			<>
				<Shortcuts run={run} />
				<Input aria-label="Team name" />
			</>,
		);
		await userEvent.type(screen.getByRole("textbox", { name: "Team name" }), "g?t");
		expect(run).not.toHaveBeenCalled();
	});

	it("leaves the keys to a combobox's search field", async () => {
		const run = vi.fn();
		render(
			<>
				<Shortcuts run={run} />
				<Combobox
					items={["Design"]}
					itemToStringLabel={String}
					value={null}
					onValueChange={vi.fn()}
				>
					<ComboboxTrigger>Choose a team</ComboboxTrigger>
					<ComboboxContent aria-label="Teams">
						<ComboboxSearchInput aria-label="Search teams" />
						<ComboboxList aria-label="Teams">
							{(team: string) => (
								<ComboboxItem key={team} value={team}>
									{team}
								</ComboboxItem>
							)}
						</ComboboxList>
					</ComboboxContent>
				</Combobox>
			</>,
		);
		await userEvent.click(screen.getByRole("button", { name: "Choose a team" }));
		await act(settle);
		await userEvent.type(screen.getByRole("combobox", { name: "Search teams" }), "g?t");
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
