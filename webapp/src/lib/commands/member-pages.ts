import { linkOptions } from "@tanstack/react-router";

import type { WorkspaceListItem } from "@/api/types.gen";

import type { NavigationEntry, NavigationPage } from "./navigation-entry";

export interface MemberNavigation {
	workspaceSlug: string;
	practicesEnabled: WorkspaceListItem["practicesEnabled"];
	showConversation: boolean;
	/** At least an admin of the workspace: the admin pages of Practices and People join their entries. */
	isAdmin: boolean;
}

/** The pages of Practices and People that stay below `admin/` and its gate. */
function sharedAdminPages(workspaceSlug: string) {
	const params = { workspaceSlug };
	return {
		practiceSetup: [
			{
				id: "practice-setup",
				link: linkOptions({
					to: "/w/$workspaceSlug/practices",
					params,
					search: { view: "workspace" },
				}),
				keywords: ["manage practices", "edit practices"],
			},
			{
				id: "practice-updates",
				link: linkOptions({ to: "/w/$workspaceSlug/admin/practices/releases", params }),
				keywords: ["catalog changes", "catalog update"],
			},
			{
				id: "create-practice",
				link: linkOptions({
					to: "/w/$workspaceSlug/practices/new",
					params,
					search: { write: true },
				}),
				keywords: ["new practice", "add practice", "define a practice"],
			},
		],
		people: [
			{
				id: "members",
				tab: "Members",
				link: linkOptions({ to: "/w/$workspaceSlug/admin/members", params }),
				keywords: ["people", "roles"],
			},
			{
				id: "team-setup",
				tab: "Team setup",
				link: linkOptions({ to: "/w/$workspaceSlug/admin/teams", params }),
				keywords: ["hide a team", "labels"],
			},
		],
	} satisfies Record<string, NavigationPage[]>;
}

/** The sidebar, the tabs and Search use the same destinations and the same membership checks. */
export function memberEntries({
	workspaceSlug,
	practicesEnabled,
	showConversation,
	isAdmin,
}: MemberNavigation): NavigationEntry[] {
	const params = { workspaceSlug };
	const conversation = linkOptions({ to: "/w/$workspaceSlug/conversation", params });
	const work = linkOptions({ to: "/w/$workspaceSlug/work", params });
	const practices = linkOptions({ to: "/w/$workspaceSlug/practices", params });
	const people = linkOptions({ to: "/w/$workspaceSlug/people", params });
	const admin = sharedAdminPages(workspaceSlug);
	const practiceAlias = linkOptions({ to: "/w/$workspaceSlug/admin/practices", params });
	const entries: NavigationEntry[] = [];
	if (showConversation) {
		entries.push({
			id: "ask-hephaestus",
			link: conversation,
			pages: [
				{
					id: "ask-hephaestus",
					link: conversation,
					keywords: ["conversation", "question", "chat"],
					// Opening a conversation marks its answers read.
					loadWrites: true,
				},
			],
		});
	}
	entries.push({
		id: "activity",
		link: work,
		pages: [
			{
				id: "activity",
				tab: "Yours",
				view: "yours",
				link: linkOptions({ ...work, search: { view: "yours" } }),
				keywords: ["your activity", "needs you", "my work", "contributions"],
			},
			{
				id: "workspace-activity",
				tab: "Workspace",
				view: "workspace",
				link: linkOptions({ ...work, search: { view: "workspace" } }),
				keywords: ["workspace activity", "team activity", "contributions", "contributors"],
			},
			{
				id: "my-reviews",
				tab: "My reviews",
				link: linkOptions({ to: "/w/$workspaceSlug/my-reviews", params }),
				keywords: ["my reviews"],
			},
		],
	});
	if (practicesEnabled) {
		entries.push({
			id: "practice-profile",
			link: practices,
			aliases: isAdmin ? [practiceAlias] : undefined,
			pages: [
				{
					id: "practice-profile",
					tab: "Yours",
					view: "yours",
					link: linkOptions({ ...practices, search: { view: "yours" } }),
					keywords: ["practice profile", "feedback", "observations", "standing"],
					// Loading feedback records the first read.
					loadWrites: true,
				},
				{
					id: "practices-across-the-workspace",
					tab: "Workspace",
					view: "workspace",
					link: linkOptions({ ...practices, search: { view: "workspace" } }),
					keywords: ["workspace practices", "practices across the workspace", "observations"],
				},
				...(isAdmin ? admin.practiceSetup : []),
			],
		});
	} else if (isAdmin) {
		// A workspace adopts its practices before it turns reviews on.
		entries.push(practiceSetupEntry(workspaceSlug));
	}
	entries.push({
		id: "teams",
		link: people,
		pages: [
			{ id: "teams", tab: "Teams", link: people, keywords: ["teams", "members"] },
			...(isAdmin ? admin.people : []),
		],
	});
	return entries;
}

function practiceSetupEntry(workspaceSlug: string): NavigationEntry {
	return {
		id: "practice-profile",
		link: linkOptions({
			to: "/w/$workspaceSlug/practices",
			params: { workspaceSlug },
			search: { view: "workspace" },
		}),
		pages: sharedAdminPages(workspaceSlug).practiceSetup,
		aliases: [linkOptions({ to: "/w/$workspaceSlug/admin/practices", params: { workspaceSlug } })],
	};
}

/** Practices and People for an instance admin who is not a member: only the pages behind the gate. */
export function nonMemberEntries(workspaceSlug: string): NavigationEntry[] {
	return [
		practiceSetupEntry(workspaceSlug),
		{
			id: "teams",
			link: linkOptions({ to: "/w/$workspaceSlug/admin/members", params: { workspaceSlug } }),
			pages: sharedAdminPages(workspaceSlug).people,
		},
	];
}

/** The goal and sent feedback belong to the account, even before someone joins a workspace. */
export function accountPages(workspaceSlug?: string) {
	const search = { chromeWorkspace: workspaceSlug };
	return [
		{
			id: "user-settings",
			link: linkOptions({ to: "/settings", search }),
			keywords: [
				"user settings",
				"account",
				"profile",
				"notifications",
				"passkeys",
				"sessions",
				"time zone",
				"email",
				"e-mail",
				"privacy",
			],
		},
		{
			id: "personal-goal",
			link: linkOptions({ to: "/our-work", search }),
			keywords: ["our work", "learning goal"],
		},
		...(workspaceSlug === undefined
			? []
			: [
					{
						id: "your-mentoring-plans" as const,
						link: linkOptions({
							to: "/w/$workspaceSlug/mentoring-plans",
							params: { workspaceSlug },
						}),
						keywords: ["milestones"],
					},
				]),
		{
			id: "feedback-history",
			link: linkOptions({ to: "/product-feedback", search }),
			keywords: ["feedback you sent", "reports", "bug reports"],
		},
	] as const;
}
