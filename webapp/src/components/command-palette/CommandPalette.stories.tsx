import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";

import { Button } from "@/components/ui/button";
import { commandList } from "@/lib/commands/command-list";
import { Stateful } from "@/stories/stateful";

import { CommandPalette } from "./CommandPalette";

const acme = { displayName: "Acme", workspaceSlug: "acme" };
const globex = { displayName: "Globex", workspaceSlug: "globex" };

const memberCommands = commandList({
	workspaces: [acme, globex],
	activeWorkspace: { workspaceSlug: "acme", practicesEnabled: true },
	isAdmin: false,
	isOwner: false,
	isAppAdmin: false,
	showConversation: true,
});

/**
 * Opens on Cmd+K on a Mac or Ctrl+K elsewhere, or from the search button in the header. Typing filters by name and by
 * other words, such as "people" for Members, and bolds the letters that matched. Arrow keys move the
 * highlight, Enter goes to the page or runs the action, and Escape closes the palette.
 *
 * It lists what the sidebar lists for the same role, and no more: a page that the role cannot open is
 * absent, not disabled.
 */
const meta = {
	component: CommandPalette,
	args: { open: true, onOpenChange: fn(), onRun: fn(), commands: memberCommands },
	render: (args) => (
		<Stateful initial={args.open}>
			{(open, setOpen) => (
				<>
					<Button variant="outline" onClick={() => setOpen(true)}>
						Search
					</Button>
					<CommandPalette
						{...args}
						open={open}
						onOpenChange={(next) => {
							args.onOpenChange(next);
							setOpen(next);
						}}
					/>
				</>
			)}
		</Stateful>
	),
	tags: ["autodocs"],
} satisfies Meta<typeof CommandPalette>;

export default meta;
type Story = StoryObj<typeof meta>;

async function search() {
	return screen.findByRole("combobox", { name: "Search pages and actions" });
}

export const Default: Story = {
	play: async () => {
		const field = await search();
		await waitFor(async () => expect(field).toHaveFocus());
		// A member sees no administration.
		const headings = [
			"You",
			"Workspace",
			"Switch workspace",
			"Settings",
			"Actions",
			"Change theme",
		];
		for (const name of headings) {
			await expect(screen.getByRole("group", { name })).toBeVisible();
		}
		await expect(screen.getAllByRole("group")).toHaveLength(headings.length);
		// The first command is highlighted, so Enter runs it at once.
		await expect(screen.getByRole("option", { name: "Practice profile" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(screen.getByRole("option", { name: "Toggle sidebar" })).toHaveAttribute(
			"aria-keyshortcuts",
			"Control+B Meta+B",
		);
	},
};

/** The search bolds what it matched, even letters that are apart. */
export const HighlightsMatches: Story = {
	play: async () => {
		await userEvent.type(await search(), "wsact");
		const option = await screen.findByRole("option", { name: "Workspace activity" });
		await waitFor(async () => expect(option).toHaveAttribute("aria-selected", "true"));
		const marked = within(option)
			.getAllByText((_, element) => element?.tagName === "MARK")
			.map((mark) => mark.textContent);
		await expect(marked).toStrictEqual(["W", "s", "ac", "t"]);
		await expect(screen.queryByRole("option", { name: "Teams" })).toBeNull();
	},
};

export const NoResults: Story = {
	play: async () => {
		const input = await search();
		// The status region exists before its message, so the message is announced when it appears.
		await expect(within(screen.getByRole("dialog")).getByRole("status")).toBeEmptyDOMElement();
		await userEvent.type(input, "quarterly bonus");
		await expect(await screen.findByText("No commands match")).toBeVisible();
		await expect(screen.queryAllByRole("option")).toHaveLength(0);
	},
};

/** Without a workspace, only the settings and the actions remain. */
export const NoWorkspace: Story = {
	args: {
		commands: commandList({
			workspaces: [],
			isAdmin: false,
			isOwner: false,
			isAppAdmin: false,
			showConversation: false,
		}),
	},
	play: async () => {
		await search();
		// The name, without the key cap that a shortcut adds to the text.
		const names = screen
			.getAllByRole("option")
			.map(
				(option) =>
					within(option).getByText(/./u, { selector: "[data-slot=command-item-text]" }).textContent,
			);
		await expect(names).toStrictEqual([
			"User settings",
			"Toggle sidebar",
			"Send feedback about Hephaestus",
			"Keyboard shortcuts",
			"Light",
			"Dark",
			"System",
		]);
	},
};

/** An owner who is also an instance admin, with several workspaces: the list scrolls. */
export const LongList: Story = {
	args: {
		commands: commandList({
			workspaces: [
				acme,
				globex,
				{ displayName: "Initech", workspaceSlug: "initech" },
				{ displayName: "Umbrella Research", workspaceSlug: "umbrella-research" },
			],
			activeWorkspace: { workspaceSlug: "acme", practicesEnabled: true },
			isAdmin: true,
			isOwner: true,
			isAppAdmin: true,
			showConversation: true,
		}),
	},
	play: async () => {
		await search();
		const list = screen.getByRole("listbox");
		await expect(list.scrollHeight).toBeGreaterThan(list.clientHeight);
		// The highlight scrolls into view at the end of the list.
		await userEvent.keyboard("{ArrowUp}");
		const last = screen.getByRole("option", { name: "System" });
		await expect(last).toHaveAttribute("aria-selected", "true");
		await waitFor(async () =>
			expect(last.getBoundingClientRect().bottom).toBeLessThanOrEqual(
				list.getBoundingClientRect().bottom + 1,
			),
		);
	},
};

/** Typing narrows the list, arrow keys move the highlight, and Enter runs it once the palette closed. */
export const RunsFromTheKeyboard: Story = {
	play: async ({ args }) => {
		await userEvent.type(await search(), "activity");
		await expect(
			screen.getAllByRole("option").map((option) => option.getAttribute("aria-keyshortcuts")),
		).toStrictEqual([null, null]);
		// Each shows its Go to keys, G then a letter, which ARIA has no notation for.
		const shown = screen.getAllByRole("option").map((option) => [
			// The search wraps the matched letters in <mark>, so the name is not the span's own text.
			option.querySelector("[data-slot=command-item-text]")?.textContent,
			option.querySelector("[data-slot=command-shortcut]")?.textContent,
		]);
		await expect(shown).toStrictEqual([
			["Activity", "\u2066G\u2069 \u2066A\u2069"],
			["Workspace activity", "\u2066G\u2069 \u2066W\u2069"],
		]);
		await userEvent.keyboard("{ArrowDown}{Enter}");
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await expect(args.onOpenChange).toHaveBeenLastCalledWith(false);
		await expect(args.onRun).toHaveBeenCalledOnce();
		await expect(args.onRun).toHaveBeenCalledWith(
			expect.objectContaining({ id: "workspace-activity" }),
		);
	},
};

/** Escape closes the palette, also with a search typed, and focus returns to what opened it. */
export const EscapeCloses: Story = {
	args: { open: false },
	play: async ({ args, canvas }) => {
		const opener = canvas.getByRole("button", { name: "Search" });
		await userEvent.click(opener);
		await userEvent.type(await search(), "team");
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await waitFor(async () => expect(opener).toHaveFocus());
		await expect(args.onRun).not.toHaveBeenCalled();
	},
};
