import { linkOptions } from "@tanstack/react-router";
import { teamNames } from "@/domain/integrations/tool-navigation";
import { OPENS_CONVERSATION, OPENS_FEEDBACK, OPENS_PRACTICE_PROFILE } from "@/lib/agent-confirm";

import type { WorkspaceListItem } from "@/api/types.gen";

import type { NavigationEntry, NavigationPage } from "@/domain/navigation/navigation-entry";
import { SETTINGS, settingsLink } from "@/domain/navigation/settings-pages";

export interface MemberNavigation {
	workspaceSlug: string;
	practicesEnabled: WorkspaceListItem["practicesEnabled"];
	showConversation: boolean;
	/** The member chose No AI: the conversation stays a tab, and Mentoring opens on Feedback. Only the sidebar reads where an entry opens. */
	choseNoAi?: boolean;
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
				link: linkOptions({ to: "/w/$workspaceSlug/admin/members", params }),
				keywords: ["members", "roles", "invite"],
			},
		],
	} satisfies Record<string, NavigationPage[]>;
}

/** The sidebar, the tabs and Search use the same destinations and the same membership checks. */
export function memberEntries({
	workspaceSlug,
	practicesEnabled,
	showConversation,
	choseNoAi,
	isAdmin,
}: MemberNavigation): NavigationEntry[] {
	const params = { workspaceSlug };
	const work = linkOptions({ to: "/w/$workspaceSlug/work", params });
	const practices = linkOptions({ to: "/w/$workspaceSlug/practices", params });
	const people = linkOptions({ to: "/w/$workspaceSlug/people", params });
	const admin = sharedAdminPages(workspaceSlug);
	const entries: NavigationEntry[] = [
		mentoringEntry({ workspaceSlug, practicesEnabled, showConversation, choseNoAi, isAdmin }),
		{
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
					// Work links to it from its head. It is no tab of Work.
					id: "my-reviews",
					link: linkOptions({ to: "/w/$workspaceSlug/my-reviews", params }),
					keywords: ["my reviews"],
				},
			],
		},
	];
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
					keywords: ["practice profile", "checks", "standing"],
					loadWrites: OPENS_PRACTICE_PROFILE,
				},
				{
					id: "practices-across-the-workspace",
					tab: "Workspace",
					view: "workspace",
					link: linkOptions({ ...practices, search: { view: "workspace" } }),
					keywords: ["workspace practices", "practices across the workspace", "checks"],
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
				link: people,
				keywords: ["directory", ...teamNames.map(({ many }) => many), "members"],
			},
			...(isAdmin ? admin.people : []),
		],
	});
	return entries;
}

/**
 * What Hephaestus and the person do together: the conversation, the feedback on their work, their goals
 * and the plans that an admin gave them. The entry opens the first of them that the person can open.
 * A member who chose No AI gets no answer in the conversation, so for them it opens Feedback, as the
 * workspace address does.
 */
export function mentoringEntry({
	workspaceSlug,
	practicesEnabled,
	showConversation,
	choseNoAi = false,
	isAdmin,
}: MemberNavigation): NavigationEntry {
	const params = { workspaceSlug };
	const conversation = {
		id: "ask-hephaestus",
		tab: "Conversation",
		link: linkOptions({ to: "/w/$workspaceSlug/conversation", params }),
		keywords: ["ask hephaestus", "question", "chat"],
		loadWrites: OPENS_CONVERSATION,
	} satisfies NavigationPage;
	const feedback = {
		id: "your-feedback",
		tab: "Feedback",
		link: linkOptions({ to: "/w/$workspaceSlug/feedback", params }),
		keywords: ["your feedback", "feedback cards", "recurring feedback"],
		loadWrites: OPENS_FEEDBACK,
	} satisfies NavigationPage;
	const goals = goalsPage(workspaceSlug);
	const pages: NavigationPage[] = [
		...(showConversation ? [conversation] : []),
		...(practicesEnabled ? [feedback] : []),
		goals,
		{
			id: "your-mentoring-plans",
			tab: "Plans",
			link: linkOptions({ to: "/w/$workspaceSlug/mentoring-plans", params }),
			keywords: ["mentoring plans", "milestones"],
		},
		...(isAdmin ? [planSetupPage(workspaceSlug)] : []),
	];
	const [first = goals] = pages;
	const opens = choseNoAi && practicesEnabled ? feedback : first;
	return { id: opens.id, link: opens.link, pages };
}

/** Where an admin writes the plans of the workspace. The person's own plans lead to it. */
function planSetupPage(workspaceSlug: string) {
	return {
		id: "mentoring-plans",
		link: linkOptions({ to: "/w/$workspaceSlug/admin/mentoring-plans", params: { workspaceSlug } }),
		keywords: ["manage mentoring plans", "milestones"],
	} satisfies NavigationPage;
}

/** The goals belong to the person, so the page opens also without a workspace. */
function goalsPage(workspaceSlug?: string) {
	return {
		id: "personal-goal",
		tab: "Goals",
		link: linkOptions({ to: "/our-work", search: { chromeWorkspace: workspaceSlug } }),
		keywords: ["our work", "learning goal", "personal goal", "preferences", "about me"],
	} satisfies NavigationPage;
}

function practiceSetupEntry(workspaceSlug: string): NavigationEntry {
	return {
		id: "practice-profile",
		link: linkOptions({ to: "/w/$workspaceSlug/admin/practices", params: { workspaceSlug } }),
		pages: sharedAdminPages(workspaceSlug).practiceSetup,
	};
}

/** Mentoring, Practices and People for an instance admin who is not a member: only the pages behind the gate. */
export function nonMemberEntries(workspaceSlug: string): NavigationEntry[] {
	const plans = planSetupPage(workspaceSlug);
	return [
		{ id: "your-mentoring-plans", link: plans.link, pages: [plans] },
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
		// A workspace shows them as tabs of Mentoring.
		...(workspaceSlug === undefined ? [goalsPage()] : []),
		{
			id: "feedback-history",
			link: linkOptions({ to: "/product-feedback", search }),
			keywords: ["feedback you sent", "reports", "bug reports"],
		},
	] as const;
}
