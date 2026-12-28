import { linkOptions } from "@tanstack/react-router";

import type { WorkspaceListItem } from "@/api/types.gen";
import { hasScmActivity } from "@/lib/provider/provider-terms";

import type { NavigationEntry, NavigationPage } from "./navigation-entry";

export interface MemberNavigation {
	workspaceSlug: string;
	practicesEnabled: WorkspaceListItem["practicesEnabled"];
	providerType?: WorkspaceListItem["providerType"];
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
				link: linkOptions({ to: "/w/$workspaceSlug/admin/practices", params }),
				keywords: ["practices", "edit practices"],
			},
			{
				id: "practice-updates",
				link: linkOptions({ to: "/w/$workspaceSlug/admin/practices/releases", params }),
			},
			{
				// The form that Practice setup's own button opens (its detail key, practice-setup-address.ts),
				// so Search and a browser assistant's open_page reach it too. Nothing is created until the
				// person presses Create practice.
				id: "create-practice",
				link: linkOptions({
					to: "/w/$workspaceSlug/admin/practices",
					params,
					search: { detail: ["practice-new:draft"] },
				}),
				keywords: ["new practice", "add practice", "define a practice"],
			},
		],
	} satisfies Record<string, NavigationPage[]>;
}

/** The sidebar, the tabs and Search use the same destinations and the same membership checks. */
export function memberEntries({
	workspaceSlug,
	practicesEnabled,
	providerType,
	showConversation,
	isAdmin,
}: MemberNavigation): NavigationEntry[] {
	const params = { workspaceSlug };
	const conversation = linkOptions({ to: "/w/$workspaceSlug/conversation", params });
	const work = linkOptions({ to: "/w/$workspaceSlug/work", params });
	const practices = linkOptions({ to: "/w/$workspaceSlug/practices", params });
	const people = linkOptions({ to: "/w/$workspaceSlug/people", params });
	const admin = sharedAdminPages(workspaceSlug);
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
			...(hasScmActivity(providerType)
				? ([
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
					] satisfies NavigationPage[])
				: ([{ id: "activity", link: work, keywords: ["my work"] }] satisfies NavigationPage[])),
			{
				id: "my-reviews",
				tab: "Reviews of your work",
				link: linkOptions({ to: "/w/$workspaceSlug/my-reviews", params }),
				keywords: ["my reviews", "reviews of your work"],
			},
		],
	});
	if (practicesEnabled) {
		entries.push({
			id: "practice-profile",
			link: practices,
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
		pages: [{ id: "teams", link: people, keywords: ["teams", "members", "team setup", "roles"] }],
	});
	return entries;
}

function practiceSetupEntry(workspaceSlug: string): NavigationEntry {
	return {
		id: "practice-profile",
		link: linkOptions({ to: "/w/$workspaceSlug/admin/practices", params: { workspaceSlug } }),
		pages: sharedAdminPages(workspaceSlug).practiceSetup,
	};
}

/** Practices and People for an instance admin who is not a member: only the pages behind the gate. */
export function nonMemberEntries(workspaceSlug: string): NavigationEntry[] {
	return [
		practiceSetupEntry(workspaceSlug),
		{
			id: "teams",
			link: linkOptions({ to: "/w/$workspaceSlug/people", params: { workspaceSlug } }),
			pages: [
				{
					id: "teams",
					link: linkOptions({ to: "/w/$workspaceSlug/people", params: { workspaceSlug } }),
				},
			],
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
