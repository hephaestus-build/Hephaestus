import { type LinkOptions, linkOptions } from "@tanstack/react-router";
import { docUrl } from "@/lib/docs-url";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { releaseNotesUrl } from "@/domain/items/source-links";
import { instanceEntries, organizationEntries, workspaceAdminEntries } from "./admin-pages";
import { accountPages, memberEntries } from "./member-pages";
import type { NavigationEntry } from "@/domain/navigation/navigation-entry";
import { settingsLink } from "@/domain/navigation/settings-pages";

import type { WorkspaceListItem } from "@/api/types.gen";
import {
	FEEDBACK_SHORTCUT,
	goToShortcut,
	type KeyboardShortcut,
	SHORTCUTS_SHEET_SHORTCUT,
	SIDEBAR_SHORTCUT,
} from "@/app/shell/keyboard-shortcuts";

/** Pages are under the headings of the sidebar and the account menu. */
export const COMMAND_GROUPS = [
	"Workspace",
	"Admin",
	"Your account",
	"Instance administration",
	"Organization administration",
	"Switch workspace",
	"Actions",
	"Help",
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
	/** A page outside the app, which opens in a new tab. */
	| { type: "open-address"; url: string }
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
			 * The page records something when it loads, such as a first read, and this sentence says
			 * what. A browser assistant never opens it: the person follows its link (ADR 0170 decision 7).
			 * The pull request that adds a write to the load of a page sets this.
			 */
			loadWrites?: string;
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
	isOrganizationAdmin?: boolean;
	/** Whether the sidebar lists Ask Hephaestus. */
	showConversation: boolean;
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
	isOrganizationAdmin = false,
	showConversation,
}: CommandListInputs): Command[] {
	const commands: Command[] = [];
	const page = (
		id: keyof typeof PAGE_LABELS,
		group: CommandGroup,
		link: LinkOptions,
		keywords: readonly string[] = [],
		options: { loadWrites?: string } = {},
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
	for (const { id, link, keywords } of accountPages(chromeWorkspace)) {
		page(id, "Your account", link, keywords);
	}
	page("ai-choice", "Your account", settingsLink("ai", "ai-choice"), ["model", "No AI", "cloud"]);
	if (isOrganizationAdmin) {
		entryPages("Organization administration", organizationEntries(chromeWorkspace));
	}
	if (isAppAdmin) {
		entryPages(
			"Instance administration",
			instanceEntries({ isOrganizationAdmin }, chromeWorkspace),
		);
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
		"Send feedback",
		"Actions",
		{ type: "send-product-feedback" },
		{
			keywords: ["bug", "idea", "question", "report", "support", "contact", "help"],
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
	if (chromeWorkspace !== undefined) {
		page(
			"workspace-ai-choice",
			"Help",
			linkOptions({
				to: "/w/$workspaceSlug/onboarding",
				params: { workspaceSlug: chromeWorkspace },
			}),
			["setup", "first steps", "models", "connect account"],
		);
	}
	const outside = (id: string, label: string, url: string, keywords: readonly string[]) =>
		action(id, label, "Help", { type: "open-address", url }, { keywords });
	outside("user-guide", "User guide", docUrl("userGuide"), ["docs", "documentation", "help"]);
	if (isAdmin || isAppAdmin) {
		outside("admin-guide", "Admin guide", docUrl("adminGuide"), ["docs", "documentation", "help"]);
	}
	outside("whats-new", "What’s new", releaseNotesUrl(), ["release notes", "version", "changelog"]);
	page("privacy", "Help", linkOptions({ to: "/privacy" }), ["data", "legal"]);
	page("imprint", "Help", linkOptions({ to: "/imprint" }), [
		"legal",
		"contact",
		"who runs this server",
		"impressum",
	]);
	page("accessibility", "Help", linkOptions({ to: "/accessibility" }), ["screen reader", "legal"]);
	page("about", "Help", linkOptions({ to: "/about" }), [
		"version",
		"commit",
		"license",
		"source code",
	]);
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
