import { type LinkOptions, linkOptions } from "@tanstack/react-router";

import type { WorkspaceListItem } from "@/api/types.gen";
import {
	FEEDBACK_SHORTCUT,
	goToShortcut,
	type KeyboardShortcut,
	SHORTCUTS_SHEET_SHORTCUT,
	SIDEBAR_SHORTCUT,
} from "@/lib/keyboard-shortcuts";

/**
 * The headings that the palette lists commands under, in this order. The sidebar's own group labels
 * name the pages, so a page is under the same heading in both.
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
 * The letter after G that goes to a page that every member's sidebar offers. Stable across releases:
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
	/**
	 * The name that the sidebar or the header gives the same page or action. `src/lib` cannot import
	 * the sidebar's labels, so `sidebar-parity.test.tsx` holds the two spellings together.
	 */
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
		id: string,
		label: string,
		group: CommandGroup,
		link: LinkOptions,
		keywords: readonly string[] = [],
		options: { loadWrites?: true } = {},
	) => {
		const letter = GO_TO_LETTERS.get(id);
		commands.push({
			kind: "page",
			id,
			label,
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

	if (activeWorkspace) {
		const { workspaceSlug, practicesEnabled } = activeWorkspace;
		const params = { workspaceSlug };
		if (practicesEnabled) {
			page(
				"practice-profile",
				"Practice profile",
				"You",
				linkOptions({ to: "/w/$workspaceSlug/practice-profile", params }),
				["feedback", "observations"],
				// Its load records the first read of the feedback on it.
				{ loadWrites: true },
			);
		}
		page("activity", "Activity", "You", linkOptions({ to: "/w/$workspaceSlug/activity", params }));
		page(
			"your-mentoring-plans",
			"Your Mentoring Plans",
			"You",
			linkOptions({ to: "/w/$workspaceSlug/mentoring-plans", params }),
			["milestones"],
		);
		if (showConversation) {
			page(
				"ask-hephaestus",
				"Ask Hephaestus",
				"You",
				linkOptions({ to: "/w/$workspaceSlug/conversation", params }),
				["conversation", "question", "chat"],
				// An open conversation marks its answers read.
				{ loadWrites: true },
			);
		}
		if (practicesEnabled) {
			page(
				"practices-across-the-workspace",
				"Practices across the workspace",
				"Workspace",
				linkOptions({ to: "/w/$workspaceSlug/practices-across-the-workspace", params }),
			);
		}
		page(
			"workspace-activity",
			"Workspace activity",
			"Workspace",
			linkOptions({ to: "/w/$workspaceSlug/workspace-activity", params }),
		);
		page("teams", "Teams", "Workspace", linkOptions({ to: "/w/$workspaceSlug/teams", params }));

		if (isAdmin) {
			page(
				"practice-reviews",
				"Practice reviews",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews/overview", params }),
			);
			page(
				"practice-setup",
				"Practice setup",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/practices", params }),
				["practices"],
			);
			// The form that Practice setup's own button opens (its detail key, practice-search.ts), so
			// Search and a browser assistant's open_page reach it too. Nothing is created until the
			// person presses Create practice.
			page(
				"create-practice",
				"Create practice",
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
				"Review settings",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/practices/review", params, search: {} }),
			);
			page(
				"members",
				"Members",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/members", params }),
				["people", "roles"],
			);
			page(
				"team-setup",
				"Team setup",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/teams", params }),
			);
			page(
				"team-projects",
				"Team projects",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/team-projects", params }),
			);
			page(
				"mentoring-plans",
				"Mentoring Plans",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/mentoring-plans", params }),
				["plan", "milestones"],
			);
			if (isOwner) {
				page(
					"member-onboarding",
					"Member onboarding",
					"Administration",
					linkOptions({ to: "/w/$workspaceSlug/admin/onboarding", params }),
				);
			}
			page(
				"integrations",
				"Integrations",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/integrations", params }),
				["GitHub", "GitLab", "Slack", "Outline"],
			);
			page(
				"workspace-ai-models",
				"AI models",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/models", params }),
			);
			page(
				"workspace-ai-usage",
				"AI usage",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/usage", params }),
			);
			page(
				"workspace-audit-log",
				"Audit log",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/audit", params, search: {} }),
			);
			page(
				"workspace-settings",
				"Workspace settings",
				"Administration",
				linkOptions({ to: "/w/$workspaceSlug/admin/settings", params }),
			);
		}
	}

	if (isAppAdmin) {
		const search = { chromeWorkspace };
		const group = "Instance administration";
		page(
			"instance-administration",
			"Instance administration",
			group,
			linkOptions({ to: "/admin", search }),
		);
		page(
			"provider-resource-cleanup",
			"Provider resource cleanup",
			group,
			linkOptions({ to: "/admin/provider-resource-cleanup", search }),
		);
		page("users", "Users", group, linkOptions({ to: "/admin/users", search }), ["accounts"]);
		page("person-data", "Person data", group, linkOptions({ to: "/admin/person-data", search }), [
			"erasure",
			"access requests",
		]);
		page(
			"research-datasets",
			"Research datasets",
			group,
			linkOptions({ to: "/admin/research", search }),
		);
		page(
			"instance-workspaces",
			"Workspaces",
			group,
			linkOptions({ to: "/admin/workspaces", search }),
		);
		page(
			"github-installations",
			"GitHub installations",
			group,
			linkOptions({ to: "/admin/github-installations", search }),
		);
		page(
			"login-providers",
			"Login providers",
			group,
			linkOptions({ to: "/admin/login-providers", search }),
			["sign-in"],
		);
		page(
			"practice-catalog",
			"Practice catalog",
			group,
			linkOptions({ to: "/admin/catalog", search }),
		);
		page("reports", "Reports", group, linkOptions({ to: "/admin/feedback", search }), [
			"product feedback",
			"bug reports",
		]);
		page("instance-ai-models", "AI models", group, linkOptions({ to: "/admin/models", search }));
		page("instance-ai-usage", "AI usage", group, linkOptions({ to: "/admin/usage", search }));
		page(
			"instance-audit-log",
			"Audit log",
			group,
			linkOptions({ to: "/admin/audit", search: { ...search, tab: "signins" } }),
		);
		page(
			"instance-failed-events",
			"Failed events",
			group,
			linkOptions({ to: "/admin/failed-events", search }),
			["replay", "webhook", "event"],
		);
		page(
			"instance-settings",
			"Instance settings",
			group,
			linkOptions({ to: "/admin/settings", search }),
			["silent mode"],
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

	if (chromeWorkspace !== undefined) {
		page(
			"ai-choice",
			"Your AI choice",
			"Settings",
			linkOptions({
				to: "/w/$workspaceSlug/onboarding",
				params: { workspaceSlug: chromeWorkspace },
				search: { returnTo },
			}),
			["model", "onboarding"],
		);
	}
	page(
		"user-settings",
		"User settings",
		"Settings",
		linkOptions({ to: "/settings", search: { chromeWorkspace } }),
		["account", "profile", "notifications"],
	);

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
