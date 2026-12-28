import { type LinkOptions, linkOptions } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { accountPages, memberPages } from "./member-pages";

import type { WorkspaceListItem } from "@/api/types.gen";
import {
	FEEDBACK_SHORTCUT,
	goToShortcut,
	type KeyboardShortcut,
	SHORTCUTS_SHEET_SHORTCUT,
	SIDEBAR_SHORTCUT,
} from "@/lib/keyboard-shortcuts";

/**
 * List workspace destinations under the same headings as the sidebar.
 */
export const COMMAND_GROUPS = [
	"You",
	"Workspace",
	"Administration",
	"Instance administration",
	"Switch workspace",
	"Settings",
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

	const destinations = activeWorkspace
		? memberPages({ ...activeWorkspace, showConversation })
		: undefined;
	for (const destination of destinations?.You ?? []) {
		page(
			destination.id,
			"You",
			destination.link,
			destination.keywords,
			"loadWrites" in destination ? { loadWrites: destination.loadWrites } : undefined,
		);
	}
	for (const { id, link, keywords } of accountPages(chromeWorkspace)) {
		page(id, "You", link, keywords);
	}
	for (const { id, link, keywords } of destinations?.Workspace ?? []) {
		page(id, "Workspace", link, keywords);
	}
	if (activeWorkspace) {
		const params = { workspaceSlug: activeWorkspace.workspaceSlug };
		if (isAdmin) {
			page(
				"practice-reviews",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews/overview", params }),
			);
			page(
				"practice-setup",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/practices", params }),
				["practices"],
			);
			// The form that Practice setup's own button opens (its detail key, practice-setup-address.ts), so
			// Search and a browser assistant's open_page reach it too. Nothing is created until the
			// person presses Create practice.
			page(
				"create-practice",
				"Administration",
				linkOptions({
					to: "/w/$workspaceSlug/admin/practices",
					params,
					search: { detail: ["practice-new:draft"] },
				}),
				["new practice", "add practice", "define a practice"],
			);
			page(
				"review-settings",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/practices/review", params, search: {} }),
				["scope", "automatic reviews"],
			);
			page(
				"members",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/members", params }),
				["people", "roles"],
			);
			page(
				"team-setup",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/teams", params }),
			);
			page(
				"team-projects",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/team-projects", params }),
			);
			page(
				"mentoring-plans",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/mentoring-plans", params }),
				["plan", "milestones"],
			);
			if (isOwner) {
				page(
					"member-onboarding",
					"Administration",
					linkOptions({ to: "/w/$workspaceSlug/admin/onboarding", params }),
				);
			}
			page(
				"integrations",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/integrations", params }),
				["GitHub", "GitLab", "Slack", "Outline"],
			);
			page(
				"workspace-ai-models",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/models", params }),
			);
			page(
				"workspace-ai-usage",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/usage", params }),
			);
			page(
				"workspace-audit-log",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/audit", params, search: {} }),
			);
			page(
				"workspace-settings",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/settings", params }),
				["hidden people", "public activity", "delete workspace"],
			);
		}
	}

	if (isAppAdmin) {
		const search = { chromeWorkspace };
		const group = "Instance administration";
		page("instance-administration", group, linkOptions({ to: "/admin", search }));
		page(
			"provider-resource-cleanup",
			group,
			linkOptions({ to: "/admin/provider-resource-cleanup", search }),
		);
		page("users", group, linkOptions({ to: "/admin/users", search }), ["accounts"]);
		page("person-data", group, linkOptions({ to: "/admin/person-data", search }), [
			"erasure",
			"access requests",
		]);
		page("research-datasets", group, linkOptions({ to: "/admin/research", search }));
		page("instance-workspaces", group, linkOptions({ to: "/admin/workspaces", search }));
		page("github-installations", group, linkOptions({ to: "/admin/github-installations", search }));
		page("login-providers", group, linkOptions({ to: "/admin/login-providers", search }), [
			"login",
			"authentication",
			"SSO",
			"OpenID Connect",
		]);
		page("practice-catalog", group, linkOptions({ to: "/admin/catalog", search }));
		page("reports", group, linkOptions({ to: "/admin/feedback", search }), [
			"reports",
			"bug reports",
		]);
		page("instance-ai-models", group, linkOptions({ to: "/admin/models", search }));
		page("instance-ai-usage", group, linkOptions({ to: "/admin/usage", search }));
		page(
			"instance-audit-log",
			group,
			linkOptions({ to: "/admin/audit", search: { ...search, tab: "signins" } }),
		);
		page("instance-failed-events", group, linkOptions({ to: "/admin/failed-events", search }), [
			"replay",
			"webhook",
			"event",
		]);
		page("instance-settings", group, linkOptions({ to: "/admin/settings", search }), [
			"silent mode",
			"public address",
			"email",
			"passkeys",
		]);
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

	if (chromeWorkspace !== undefined) {
		page(
			"ai-choice",
			"Settings",
			linkOptions({
				to: "/w/$workspaceSlug/onboarding",
				params: { workspaceSlug: chromeWorkspace },
				search: { returnTo },
			}),
			["model", "onboarding"],
		);
	}
	page("user-settings", "Settings", linkOptions({ to: "/settings", search: { chromeWorkspace } }), [
		"account",
		"profile",
		"notifications",
		"passkeys",
		"sessions",
		"time zone",
		"email",
		"privacy",
	]);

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
	const themeKeywords = ["theme", "appearance", "mode"];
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
