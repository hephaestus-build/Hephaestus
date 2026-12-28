import { type LinkOptions, linkOptions } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { instanceEntries, workspaceAdminEntries } from "./admin-pages";
import { accountPages, memberEntries } from "./member-pages";
import type { NavigationEntry } from "./navigation-entry";

import type { WorkspaceListItem } from "@/api/types.gen";
import {
	FEEDBACK_SHORTCUT,
	goToShortcut,
	type KeyboardShortcut,
	SHORTCUTS_SHEET_SHORTCUT,
	SIDEBAR_SHORTCUT,
} from "@/lib/keyboard-shortcuts";

/** Pages are under the headings of the sidebar and the account menu. */
export const COMMAND_GROUPS = [
	"Workspace",
	"Admin",
	"Your account",
	"Instance administration",
	"Switch workspace",
	"Actions",
	"Change theme",
] as const;

export type CommandGroup = (typeof COMMAND_GROUPS)[number];

/**
 * The letter after G that goes to a page that members can open. Stable across releases:
 * people learn them. Administration pages get none.
 */
export const GO_TO_LETTERS: ReadonlyMap<string, string> = new Map([
	["practice-profile", "p"],
	["activity", "a"],
	["your-mentoring-plans", "m"],
	["ask-hephaestus", "h"],
	["workspace-activity", "w"],
	["teams", "t"],
	["user-settings", "s"],
]);

/** An action that the palette cannot express as a page. The app shell runs it. */
export type CommandAction =
	| { type: "toggle-sidebar" }
	| { type: "send-product-feedback" }
	| { type: "show-keyboard-shortcuts" }
	| { type: "set-theme"; theme: "light" | "dark" | "system" }
	| {
			type: "switch-workspace";
			workspace: Pick<WorkspaceListItem, "displayName" | "workspaceSlug">;
	  };

interface CommandBase {
	/** Stable across renders and releases: shortcuts and tools refer to a command by it. */
	id: string;
	/** The visible name of the page or action. */
	label: string;
	group: CommandGroup;
	/** Other words that find the command. */
	keywords: readonly string[];
	/** The app listens for it outside the palette; the palette only shows it. */
	shortcut?: KeyboardShortcut;
}

export type Command =
	| (CommandBase & {
			kind: "page";
			link: LinkOptions;
			/**
			 * The page records something when it loads, such as a first read. A browser assistant never
			 * opens it: the person follows its link (ADR 0170 decision 7). The pull request that adds a
			 * write to the load of a page sets this.
			 */
			loadWrites?: true;
	  })
	| (CommandBase & { kind: "action"; action: CommandAction });

export interface CommandListInputs {
	workspaces: readonly Pick<WorkspaceListItem, "displayName" | "workspaceSlug">[];
	/** The workspace that the app chrome shows, if any. */
	activeWorkspace?: Pick<WorkspaceListItem, "workspaceSlug" | "practicesEnabled">;
	/** At least an admin of the active workspace. */
	isAdmin: boolean;
	/** The owner of the active workspace. */
	isOwner: boolean;
	/** An instance admin (ADR 0017). */
	isAppAdmin: boolean;
	/** Whether the sidebar lists Ask Hephaestus. */
	showConversation: boolean;
	/** Where "Your AI choice" returns after a change: the page that the reader left. */
	returnTo?: string;
}

/**
 * Every page and action that the palette offers, for one person in one workspace. It offers what the
 * sidebar offers for the same role: a page that the role cannot open is absent, never disabled.
 */
export function commandList({
	workspaces,
	activeWorkspace,
	isAdmin,
	isOwner,
	isAppAdmin,
	showConversation,
	returnTo,
}: CommandListInputs): Command[] {
	const commands: Command[] = [];
	const page = (
		id: keyof typeof PAGE_LABELS,
		group: CommandGroup,
		link: LinkOptions,
		keywords: readonly string[] = [],
		options: { loadWrites?: true } = {},
	) => {
		const letter = GO_TO_LETTERS.get(id);
		commands.push({
			kind: "page",
			id,
			label: PAGE_LABELS[id],
			group,
			keywords,
			link,
			shortcut: letter === undefined ? undefined : goToShortcut(letter),
			...options,
		});
	};
	const action = (
		id: string,
		label: string,
		group: CommandGroup,
		command: CommandAction,
		options: { keywords?: readonly string[]; shortcut?: KeyboardShortcut } = {},
	) =>
		commands.push({
			kind: "action",
			id,
			label,
			group,
			keywords: options.keywords ?? [],
			shortcut: options.shortcut,
			action: command,
		});
	// Global pages keep the workspace that the app chrome shows (webapp/AGENTS.md § Routing).
	const chromeWorkspace = activeWorkspace?.workspaceSlug;

	const entryPages = (group: CommandGroup, entries: readonly NavigationEntry[]) => {
		for (const { id, link, keywords, loadWrites } of entries.flatMap((entry) => entry.pages)) {
			page(id, group, link, keywords, { loadWrites });
		}
	};
	if (activeWorkspace) {
		entryPages("Workspace", memberEntries({ ...activeWorkspace, showConversation, isAdmin }));
		if (isAdmin) {
			entryPages(
				"Admin",
				workspaceAdminEntries({ workspaceSlug: activeWorkspace.workspaceSlug, isOwner }),
			);
		}
	}
	page(
		"home",
		"Your account",
		linkOptions({ to: "/home", search: { chromeWorkspace } }),
		["your feedback"],
		{ loadWrites: true },
	);

	for (const { id, link, keywords } of accountPages(chromeWorkspace)) {
		page(id, "Your account", link, keywords);
	}
	page(
		"personal-goal",
		"Your account",
		linkOptions({ to: "/home", search: { chromeWorkspace }, hash: "goal" }),
		["your goal", "our work"],
		{ loadWrites: true },
	);
	page(
		"your-mentoring-plans",
		"Your account",
		linkOptions({ to: "/home/plans" }),
		["mentoring plans", "milestones"],
		{ loadWrites: true },
	);
	if (chromeWorkspace !== undefined) {
		page(
			"ai-choice",
			"Your account",
			linkOptions({
				to: "/w/$workspaceSlug/onboarding",
				params: { workspaceSlug: chromeWorkspace },
				search: { returnTo },
			}),
			["model", "onboarding"],
		);
	}
	if (isAppAdmin) {
		entryPages("Instance administration", instanceEntries(chromeWorkspace));
	}

	for (const workspace of workspaces) {
		if (workspace.workspaceSlug !== chromeWorkspace) {
			action(
				`switch-workspace:${workspace.workspaceSlug}`,
				workspace.displayName,
				"Switch workspace",
				{ type: "switch-workspace", workspace },
				{ keywords: [workspace.workspaceSlug, "workspace"] },
			);
		}
	}

	action(
		"toggle-sidebar",
		"Toggle sidebar",
		"Actions",
		{ type: "toggle-sidebar" },
		{
			keywords: ["navigation"],
			shortcut: SIDEBAR_SHORTCUT,
		},
	);
	action(
		"send-product-feedback",
		"Send feedback about Hephaestus",
		"Actions",
		{ type: "send-product-feedback" },
		{
			keywords: ["bug", "idea", "report"],
			shortcut: FEEDBACK_SHORTCUT,
		},
	);
	action(
		"keyboard-shortcuts",
		"Keyboard shortcuts",
		"Actions",
		{ type: "show-keyboard-shortcuts" },
		{ keywords: ["keys", "help"], shortcut: SHORTCUTS_SHEET_SHORTCUT },
	);
	const themeKeywords = ["theme", "appearance", "light mode", "dark mode"];
	action(
		"theme-light",
		"Light",
		"Change theme",
		{ type: "set-theme", theme: "light" },
		{ keywords: themeKeywords },
	);
	action(
		"theme-dark",
		"Dark",
		"Change theme",
		{ type: "set-theme", theme: "dark" },
		{ keywords: themeKeywords },
	);
	action(
		"theme-system",
		"System",
		"Change theme",
		{ type: "set-theme", theme: "system" },
		{
			keywords: themeKeywords,
		},
	);

	return commands;
}
