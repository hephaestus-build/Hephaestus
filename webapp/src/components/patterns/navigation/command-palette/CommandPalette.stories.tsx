import { type ComponentProps, useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { repositoryMark } from "@/stories/integrations/pattern-slots";
import { exampleReference } from "@/stories/integrations/test-data";

import { KeyboardShortcutsSheet } from "@/components/patterns/navigation/keyboard-shortcuts/KeyboardShortcutsSheet";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { type Command, commandList } from "@/lib/commands/command-list";
import { shortcutSheet } from "@/lib/commands/shortcut-sheet";
import { APPLE, COMMAND_PALETTE_SHORTCUT, useShellShortcut } from "@/lib/keyboard-shortcuts";
import { Stateful } from "@/stories/stateful";

import { CommandPalette } from "./CommandPalette";
import { dataPages, memberSearchPage } from "./palette-pages";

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

const adminCommands = commandList({
	workspaces: [acme, globex],
	activeWorkspace: { workspaceSlug: "acme", practicesEnabled: true },
	isAdmin: true,
	isOwner: false,
	isAppAdmin: false,
	showConversation: true,
});

const hub = exampleReference({
	provider: "GITHUB",
	host: "github.com",
	kind: "scm.repository",
	id: "24",
	path: "acme/api",
});
const lab = exampleReference({
	provider: "GITLAB",
	host: "git.acme.test",
	kind: "scm.repository",
	id: "25",
	path: "acme/api",
});

/** An admin's practices, each with its settings, and the workspace's repositories. */
const adminDataPages = dataPages({
	repositoryMark,
	workspaceSlug: "acme",
	isAdmin: true,
	practicesEnabled: true,
	practices: [
		{
			name: "Clear pull request descriptions",
			level: { kind: "practice", id: "clear-descriptions" },
		},
		{
			name: "Small, focused changes",
			level: { kind: "practice", id: "small-changes" },
		},
	],
	practiceSettings: [
		{
			name: "Clear pull request descriptions",
			level: { kind: "practice-edit", id: "clear-descriptions" },
		},
		{
			name: "Small, focused changes",
			level: { kind: "practice", id: "small-changes" },
		},
	],
	repositories: [
		{ id: 24, key: "acme/api", reference: hub },
		{ id: 25, key: "acme/api", reference: lab },
	],
	sources: [
		{ ...hub.origin, connectionId: 91 },
		{ ...lab.origin, connectionId: 92 },
	],
});

/**
 * Opens on Cmd+K on a Mac or Ctrl+K elsewhere, or from the search button in the header. Typing filters by name and by
 * other words, such as "people" for Members, and bolds the letters that matched. Arrow keys move the
 * highlight, Enter goes to the page or runs the action, and Escape closes the palette.
 *
 * The palette lists the pages available to the person's role. Search also finds practices and, for
 * admins, practice settings, repositories and members. Where Hephaestus can answer, the person can
 * open a conversation about the page or use the search text as a draft question.
 */
const meta = preview.meta({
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
	parameters: { docs: isolatedDocs },
});

async function search() {
	return screen.findByRole("combobox", { name: "Search pages and actions" });
}

export const Default = meta.story({
	args: { canAskAboutPage: true },
	play: async () => {
		const field = await search();
		await expect(screen.queryByRole("option", { name: "Ask about this page" })).toBeNull();
		await waitFor(async () => expect(field).toHaveFocus());
		// Summoned from the keyboard many times a day, so it neither fades nor scales (§ Motion).
		await expect(screen.getByRole("dialog").className).not.toMatch(/starting-style|ending-style/u);
		// A member sees no administration.
		const headings = [
			"Workspace",
			"Your account",
			"Switch workspace",
			"Actions",
			"Help",
			"Change theme",
		];
		for (const name of headings) {
			await expect(screen.getByRole("group", { name })).toBeVisible();
		}
		await expect(screen.getAllByRole("group")).toHaveLength(headings.length);
		// The first command is highlighted, so Enter runs it at once.
		await expect(screen.getByRole("option", { name: /^Ask Hephaestus/u })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(screen.getByRole("option", { name: "Toggle sidebar" })).toHaveAttribute(
			"aria-keyshortcuts",
			APPLE ? "Meta+B Control+B" : "Control+B Meta+B",
		);
	},
});

/** The search bolds what it matched, even letters that are apart. */
export const HighlightsMatches = meta.story({
	play: async () => {
		await userEvent.type(await search(), "wkspac");
		const option = await screen.findByRole("option", { name: "Work: Workspace" });
		await waitFor(async () => expect(option).toHaveAttribute("aria-selected", "true"));
		const marked = within(option)
			.getAllByText((_, element) => element?.tagName === "MARK")
			.map((mark) => mark.textContent);
		await expect(marked).toStrictEqual(["W", "k", "spac"]);
		await expect(screen.queryByRole("option", { name: "Teams" })).toBeNull();
	},
});

export const NoResults = meta.story({
	play: async () => {
		const input = await search();
		// The status region exists before its message, so the message is announced when it appears.
		await expect(within(screen.getByRole("dialog")).getByRole("status")).toBeEmptyDOMElement();
		await userEvent.type(input, "quarterly bonus");
		await expect(await screen.findByText("No results")).toBeVisible();
		await expect(screen.queryAllByRole("option")).toHaveLength(0);
	},
});

/** Account pages and actions work before someone joins a workspace. */
export const NoWorkspace = meta.story({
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
			"Settings",
			"Goal and plans: Goal",
			"Feedback you sent",
			"Your AI choice",
			"Toggle sidebar",
			"Send feedback",
			"Keyboard shortcuts",
			"User guide",
			"What’s new",
			"Privacy",
			"Imprint",
			"Accessibility",
			"About",
			"Light",
			"Dark",
			"System",
		]);
	},
});

/** An owner who is also an instance admin, with several workspaces: the list scrolls. */
export const LongList = meta.story({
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
});

/** Typing narrows the list, arrow keys move the highlight, and Enter runs it once the palette closed. */
export const RunsFromTheKeyboard = meta.story({
	play: async ({ args }) => {
		await userEvent.type(await search(), "activity");
		await expect(
			screen.getAllByRole("option").map((option) => option.getAttribute("aria-keyshortcuts")),
		).toStrictEqual([null, null, null]);
		// Each shows its Go to keys, G then a letter, which ARIA has no notation for.
		const shown = screen.getAllByRole("option").map((option) => [
			// The search wraps the matched letters in <mark>, so the name is not the span's own text.
			option.querySelector("[data-slot=command-item-text]")?.textContent,
			option.querySelector("[data-slot=command-shortcut]")?.textContent,
		]);
		await expect(shown).toStrictEqual([
			["Work: Yours", "\u2066G\u2069 \u2066A\u2069"],
			["Work: Workspace", "\u2066G\u2069 \u2066W\u2069"],
			// It holds the choice about public activity.
			["Settings", "\u2066G\u2069 \u2066S\u2069"],
		]);
		await userEvent.keyboard("{ArrowDown}");
		await expect(screen.getByRole("option", { name: "Work: Workspace" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await userEvent.keyboard("{Enter}");
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await expect(args.onOpenChange).toHaveBeenLastCalledWith(false);
		await expect(args.onRun).toHaveBeenCalledOnce();
		await expect(args.onRun).toHaveBeenCalledWith(
			expect.objectContaining({ id: "workspace-activity" }),
		);
	},
});

/** Escape first clears a typed search, then closes the palette, and focus returns to its opener. */
export const EscapeCloses = meta.story({
	args: { open: false },
	play: async ({ args, canvas }) => {
		const opener = canvas.getByRole("button", { name: "Search" });
		await userEvent.click(opener);
		const input = await search();
		await userEvent.type(input, "team");
		await userEvent.keyboard("{Escape}");
		await expect(input).toHaveValue("");
		screen.getByRole("dialog");
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await waitFor(async () => expect(opener).toHaveFocus());
		await expect(args.onRun).not.toHaveBeenCalled();
	},
});

/** An open dialog with the palette's shortcut listening, as the app's header listens for it. */
function PaletteOverDialog(args: ComponentProps<typeof CommandPalette>) {
	const [open, setOpen] = useState(false);
	useShellShortcut(COMMAND_PALETTE_SHORTCUT, () => setOpen((current) => !current));
	return (
		<>
			<Dialog defaultOpen>
				<DialogContent>
					<DialogHeader>
						<DialogTitle>Rename practice</DialogTitle>
					</DialogHeader>
					<DialogBody>
						<Input aria-label="Name" defaultValue="Clear pull request descriptions" />
					</DialogBody>
				</DialogContent>
			</Dialog>
			<CommandPalette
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

/**
 * The shortcut opens the palette over an open dialog, which stays open and inert under it. Each
 * Escape closes one layer, the palette first, and focus goes back to the field it left.
 */
export const OverAnOpenDialog = meta.story({
	args: { open: false },
	render: (args) => <PaletteOverDialog {...args} />,
	play: async ({ args }) => {
		const underlying = await screen.findByRole("dialog", { name: "Rename practice" });
		const name = within(underlying).getByRole("textbox", { name: "Name" });
		await waitFor(async () => expect(name).toHaveFocus());
		await userEvent.keyboard(APPLE ? "{Meta>}k{/Meta}" : "{Control>}k{/Control}");
		const field = await search();
		await waitFor(async () => expect(field).toHaveFocus());
		// The palette makes the page inert as it opens, which can land a frame after its focus.
		await waitFor(async () => expect(underlying.closest("[inert]")).not.toBeNull());
		await userEvent.keyboard("{Escape}");
		await waitFor(async () =>
			expect(screen.queryByRole("dialog", { name: "Search pages and actions" })).toBeNull(),
		);
		await expect(screen.getByRole("dialog", { name: "Rename practice" })).toBe(underlying);
		await waitFor(async () => expect(name).toHaveFocus());
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await expect(args.onRun).not.toHaveBeenCalled();
	},
});

/** The same path on two tools opens a different connection in each group. */
export const SamePath = meta.story({
	args: { commands: adminCommands, dataPages: adminDataPages },
	play: async () => {
		await userEvent.type(await search(), "acme/api");
		for (const name of ["GitHub repositories · github.com", "GitLab projects · git.acme.test"]) {
			const group = await screen.findByRole("group", { name });
			const option = within(group).getByRole("option", { name: "acme/api" });
			await expect(option).toBeVisible();
			await expect(within(option).getByText("acme/api", { selector: "mark" })).toHaveTextContent(
				"acme/api",
			);
			await expect(within(option).queryByRole("link")).toBeNull();
		}
	},
});
export const RecentSources = meta.story({
	args: {
		commands: adminCommands,
		recent: adminDataPages.filter((page) => page.group === "Source control"),
	},
	play: async () => {
		const recent = within(await screen.findByRole("group", { name: "Recent" }));
		await expect(
			recent.getByRole("option", { name: /acme\/api GitLab projects · git.acme.test/u }),
		).toBeVisible();
	},
});

/** Typing a practice's name finds its practice page, and for an admin its settings, under their headings. */
export const PracticesByName = meta.story({
	args: {
		commands: adminCommands,
		dataPages: adminDataPages,
		searchPages: (query) => [memberSearchPage("acme", query)],
	},
	play: async ({ args }) => {
		const field = await search();
		// Unsearched, it lists pages and actions only.
		await expect(screen.queryByRole("group", { name: "Practices" })).toBeNull();
		await userEvent.type(field, "clear desc");
		const practices = await screen.findByRole("group", { name: "Practices" });
		const settings = screen.getByRole("group", { name: "Practice settings" });
		await expect(
			within(practices).getByRole("option", { name: "Clear pull request descriptions" }),
		).toBeVisible();
		await expect(
			within(settings).getByRole("option", { name: "Clear pull request descriptions" }),
		).toBeVisible();
		await expect(
			within(screen.getByRole("group", { name: "Members" })).getByRole("option", {
				name: "Search members for “clear desc”",
			}),
		).toBeVisible();
		await userEvent.click(
			within(settings).getByRole("option", { name: "Clear pull request descriptions" }),
		);
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await expect(args.onRun).toHaveBeenCalledWith(
			expect.objectContaining({ id: "practice-settings:acme:clear-descriptions" }),
		);
	},
});

const instanceAndWorkspaceCommands = commandList({
	workspaces: [acme],
	activeWorkspace: { workspaceSlug: "acme", practicesEnabled: true },
	isAdmin: true,
	isOwner: true,
	isAppAdmin: true,
	showConversation: true,
});

/** A tool name finds its own administration page as well as connection and account settings. */
export const ToolSearch = meta.story({
	args: { commands: instanceAndWorkspaceCommands },
	play: async () => {
		await userEvent.type(await search(), "GitHub");
		await expect(
			await screen.findByRole("option", { name: "Workspaces: GitHub installations" }),
		).toBeVisible();
		await expect(screen.getByRole("option", { name: "Integrations" })).toBeVisible();
		await expect(
			within(screen.getByRole("group", { name: "Your account" })).getByRole("option", {
				name: /^Settings/u,
			}),
		).toBeVisible();
	},
});

/** Recent pages lose their group headings. Keep the scope on each admin result. */
export const RecentAdminPages = meta.story({
	args: {
		commands: instanceAndWorkspaceCommands,
		recent: instanceAndWorkspaceCommands.filter(
			(command): command is Extract<Command, { kind: "page" }> =>
				command.kind === "page" && command.label === "AI models: Usage and budget",
		),
	},
	play: async ({ args }) => {
		await search();
		const recent = within(screen.getByRole("group", { name: "Recent" }));
		await expect(
			recent.getByRole("option", { name: "AI models: Usage and budget Workspace" }),
		).toHaveAttribute("aria-selected", "true");
		await expect(
			recent.getByRole("option", { name: "AI models: Usage and budget Instance" }),
		).toBeVisible();
		await userEvent.keyboard("{ArrowDown}{Enter}");
		await waitFor(async () =>
			expect(args.onRun).toHaveBeenCalledWith(expect.objectContaining({ id: "instance-ai-usage" })),
		);
		await userEvent.click(screen.getByRole("button", { name: "Search" }));
		await search();
	},
});

/** The pages opened last from the palette list first while the search is empty. */
export const RecentPages = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		commands: adminCommands,
		recent: [
			...adminDataPages.filter((page) => page.label === "Small, focused changes"),
			...memberCommands.filter(
				(command): command is Extract<Command, { kind: "page" }> =>
					command.kind === "page" && command.id === "teams",
			),
		],
	},
	play: async () => {
		await search();
		const recent = screen.getByRole("group", { name: "Recent" });
		await expect(
			within(recent)
				.getAllByRole("option")
				.map((option) => option.querySelector("[data-slot=command-item-text]")?.textContent),
		).toStrictEqual(["Small, focused changes", "Small, focused changes", "People"]);
		await expect(
			within(recent).getByRole("option", { name: "Small, focused changes Practices" }),
		).toBeVisible();
		await expect(
			within(recent).getByRole("option", { name: "Small, focused changes Practice settings" }),
		).toBeVisible();
		await expect(screen.getAllByRole("group")[0]).toBe(recent);
		await expect(screen.getAllByRole("option")[0]).toHaveAttribute("aria-selected", "true");
		// A search lists each page once, under its own heading.
		await userEvent.type(await search(), "people");
		await expect(screen.queryByRole("group", { name: "Recent" })).toBeNull();
		await userEvent.clear(await search());
		const restored = await screen.findByRole("group", { name: "Recent" });
		const labels = restored.querySelectorAll<HTMLElement>("[data-slot=command-item-text]");
		for (const label of labels) {
			await expect(label.scrollWidth).toBeLessThanOrEqual(label.clientWidth);
		}
	},
});

function rows() {
	return screen.getAllByRole("option").map((option) => option.textContent);
}

/** Open the panel with the existing draft or follow the link to the full conversation. */
export const AskAboutThisPage = meta.story({
	args: { onAsk: fn(), canAskAboutPage: true },
	play: async ({ args }) => {
		const field = await search();
		const you = within(screen.getByRole("group", { name: "Workspace" }));
		await expect(you.getByRole("option", { name: /^Ask Hephaestus/u })).toBeVisible();
		const action = { name: "Ask about this page" };
		await expect(you.getByRole("option", action)).toHaveAttribute("data-agent-confirm");
		await userEvent.type(field, "teams");
		await expect(screen.queryByRole("option", action)).toBeNull();
		await expect(rows().at(-1)).toBe("Ask Hephaestus: “teams”");
		await userEvent.clear(field);
		await userEvent.click(await screen.findByRole("option", action));
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await expect(args.onAsk).toHaveBeenCalledOnce();
		await expect(args.onAsk).toHaveBeenCalledWith("");
		await expect(args.onRun).not.toHaveBeenCalled();
	},
});

/**
 * The typed words become a question to Hephaestus: the last row when pages match, and the one row when
 * nothing does. It only fills the draft; the person sends it.
 */
export const AskHephaestus = meta.story({
	args: { onAsk: fn() },
	play: async ({ args }) => {
		const field = await search();
		await expect(screen.queryByRole("option", { name: "Ask about this page" })).toBeNull();
		await userEvent.type(field, "teams");
		await waitFor(async () => expect(rows().at(-1)).toBe("Ask Hephaestus: “teams”"));
		await userEvent.type(field, " that review my work?");
		await waitFor(async () =>
			expect(rows()).toStrictEqual(["Ask Hephaestus: “teams that review my work?”"]),
		);
		await expect(screen.getByRole("option")).toHaveAttribute("data-agent-confirm");
		await expect(screen.queryByText("No results")).toBeNull();
		await userEvent.keyboard("{Enter}");
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await expect(args.onAsk).toHaveBeenCalledOnce();
		await expect(args.onAsk).toHaveBeenCalledWith("teams that review my work?");
		await expect(args.onRun).not.toHaveBeenCalled();
	},
});

/** While names load, the palette tells the reader that the search is still in progress. */
export const NamesLoading = meta.story({
	args: { dataPagesLoading: true },
	play: async () => {
		await userEvent.type(await search(), "quarterly bonus");
		await expect(screen.getByRole("listbox")).toHaveAttribute("aria-busy", "true");
		await expect(await screen.findByText("Searching…")).toBeVisible();
	},
});

/** A failed search identifies the sources that did not load. */
export const NamesDidNotLoad = meta.story({
	args: { dataPagesFailed: ["Practices", "Source control"] },
	play: async () => {
		await userEvent.type(await search(), "quarterly bonus");
		await expect(
			await screen.findByText("Hephaestus could not load practices and source control. Try again."),
		).toBeVisible();
	},
});

/** The palette and the keyboard shortcuts sheet, each with the shortcut that opens it, as the app shell wires them. */
function PaletteAndShortcutsSheet(args: ComponentProps<typeof CommandPalette>) {
	const [open, setOpen] = useState(false);
	const [sheetOpen, setSheetOpen] = useState(false);
	const [characterKeysOn, setCharacterKeysOn] = useState(true);
	useShellShortcut(COMMAND_PALETTE_SHORTCUT, () => setOpen((current) => !current));
	return (
		<>
			<CommandPalette
				{...args}
				open={open}
				onOpenChange={(next) => {
					args.onOpenChange(next);
					setOpen(next);
				}}
				onRun={(command) => {
					args.onRun(command);
					if (command.id === "keyboard-shortcuts") {
						setSheetOpen(true);
					}
				}}
			/>
			<KeyboardShortcutsSheet
				open={sheetOpen}
				onOpenChange={setSheetOpen}
				groups={shortcutSheet(memberCommands)}
				apple={APPLE}
				characterKeysOn={characterKeysOn}
				onCharacterKeysOnChange={setCharacterKeysOn}
			/>
		</>
	);
}

/**
 * In the palette's search, "?" is a letter to search for, so the sheet opens from the palette's own
 * row. The palette then opens over the sheet, which stays open and inert under it, and each Escape
 * closes one layer.
 */
export const WithTheShortcutsSheet = meta.story({
	args: { open: false },
	render: (args) => <PaletteAndShortcutsSheet {...args} />,
	play: async () => {
		const press = APPLE ? "{Meta>}k{/Meta}" : "{Control>}k{/Control}";
		await userEvent.keyboard(press);
		const field = await search();
		await waitFor(async () => expect(field).toHaveFocus());
		await userEvent.keyboard("?");
		await expect(field).toHaveValue("?");
		await expect(screen.queryByRole("dialog", { name: "Keyboard shortcuts" })).toBeNull();

		await userEvent.clear(field);
		await userEvent.type(field, "keyboard shortcuts");
		await userEvent.keyboard("{Enter}");
		const sheet = await screen.findByRole("dialog", { name: "Keyboard shortcuts" });
		await waitFor(async () =>
			expect(screen.queryByRole("dialog", { name: "Search pages and actions" })).toBeNull(),
		);
		await waitFor(async () => expect(sheet.contains(document.activeElement)).toBe(true));

		await userEvent.keyboard(press);
		await waitFor(async () =>
			expect(screen.getByRole("combobox", { name: "Search pages and actions" })).toHaveFocus(),
		);
		await waitFor(async () => expect(sheet.closest("[inert]")).not.toBeNull());
		await userEvent.keyboard("{Escape}");
		await waitFor(async () =>
			expect(screen.queryByRole("dialog", { name: "Search pages and actions" })).toBeNull(),
		);
		await expect(screen.getByRole("dialog", { name: "Keyboard shortcuts" })).toBe(sheet);
		await waitFor(async () => expect(sheet.contains(document.activeElement)).toBe(true));
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
	},
});

export const FindReview = meta.story({
	args: {
		dataPages: [
			{
				kind: "data-page",
				group: "My reviews",
				label: "Fix the login form",
				keywords: ["review"],
				id: "review:acme:login",
				link: {
					to: "/w/$workspaceSlug/reviews/$reviewId",
					params: { workspaceSlug: "acme", reviewId: "6c2a1585-8d81-46d4-b8f4-224736b680d7" },
				},
			},
		],
	},
	play: async ({ args }) => {
		await userEvent.type(await search(), "login");
		await userEvent.click(screen.getByRole("option", { name: /Fix the login form/u }));
		await expect(args.onRun).toHaveBeenCalled();
	},
});
