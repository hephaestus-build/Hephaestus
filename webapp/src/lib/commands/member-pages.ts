import { linkOptions } from "@tanstack/react-router";
import { teamNames, teamSetupLabel } from "@/runtime/tool-navigation";

import type { WorkspaceListItem } from "@/api/types.gen";

import type { NavigationEntry, NavigationPage } from "./navigation-entry";
import { SETTINGS, settingsLink } from "./settings-pages";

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
				link: linkOptions({ to: "/w/$workspaceSlug/admin/practices", params }),
				keywords: ["practices", "edit practices"],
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
		people: [
			{
				id: "members",
				tab: "Members",
				link: linkOptions({ to: "/w/$workspaceSlug/admin/members", params }),
				keywords: ["people", "roles"],
			},
			{
				id: "team-setup",
				tab: teamSetupLabel,
				link: linkOptions({ to: "/w/$workspaceSlug/admin/teams", params }),
				keywords: [...teamNames.flatMap(({ one }) => [`hide a ${one}`, `${one} setup`]), "labels"],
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
				keywords: [
					"workspace activity",
					...teamNames.map(({ one }) => `${one} activity`),
					"contributions",
					"contributors",
				],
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
			{
				id: "teams",
				tab: "Directory",
				link: people,
				keywords: ["directory", ...teamNames.map(({ many }) => many), "members"],
			},
			...(isAdmin ? admin.people : []),
		],
	});
	return entries;
}

/**
 * The person's own goals and plans. They have no place in the sidebar: Practices leads to them, and
 * Search. The goals open also without a workspace.
 */
export function goalEntry(workspaceSlug?: string) {
	const goal = linkOptions({ to: "/our-work", search: { chromeWorkspace: workspaceSlug } });
	return {
		id: "personal-goal",
		link: goal,
		pages: [
			{
				id: "personal-goal",
				tab: "Goals",
				link: goal,
				keywords: ["our work", "learning goal", "personal goal", "preferences", "about me"],
			},
			...(workspaceSlug === undefined
				? []
				: [
						{
							id: "your-mentoring-plans" as const,
							tab: "Plans",
							link: linkOptions({
								to: "/w/$workspaceSlug/mentoring-plans",
								params: { workspaceSlug },
							}),
							keywords: ["mentoring plans", "milestones"],
						},
					]),
		],
	} satisfies NavigationEntry;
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
			link: linkOptions({ to: "/w/$workspaceSlug/admin/members", params: { workspaceSlug } }),
			pages: sharedAdminPages(workspaceSlug).people,
		},
	];
}

/** Pages of the person, not of a workspace. */
export function accountPages(workspaceSlug?: string) {
	const search = { chromeWorkspace: workspaceSlug };
	return [
		{
			id: "user-settings",
			link: settingsLink("menu"),
			keywords: [
				...Object.values(SETTINGS).flatMap(({ label, keywords }) => [label, ...keywords]),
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
		...goalEntry(workspaceSlug).pages,
		{
			id: "feedback-history",
			link: linkOptions({ to: "/product-feedback", search }),
			keywords: ["feedback you sent", "reports", "bug reports"],
		},
	] as const;
}
