import { linkOptions } from "@tanstack/react-router";
import { searchableSettings } from "@/app/settings/searchable-settings";
import { teamNames } from "@/domain/items/team-noun";
import {
	OPENS_CONVERSATION,
	OPENS_FEEDBACK,
	OPENS_PRACTICE_PROFILE,
} from "@/modules/platform/navigation/shared/open-confirmation";

import type { WorkspaceListItem } from "@/api/types.gen";

import type { NavigationEntry, NavigationPage } from "@/domain/navigation/navigation-entry";
import { settingsLink } from "@/domain/navigation/settings-pages";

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
		// A workspace sets up its practices before it turns reviews on.
		entries.push(practiceSetupEntry(workspaceSlug));
	}
	entries.push(learningEntry(workspaceSlug, isAdmin), {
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
			id: "your-programs",
			tab: "Programs",
			link: linkOptions({ to: "/w/$workspaceSlug/plans/programs", params }),
			keywords: ["programs", "steps", "due dates"],
		},
		...(isAdmin ? [manageProgramsPage(workspaceSlug)] : []),
	];
	const [first = goals] = pages;
	const opens = choseNoAi && practicesEnabled ? feedback : first;
	return { id: opens.id, link: opens.link, pages };
}

/** What somebody can get better at, what to try and what helps. Every member reads it. */
function learningEntry(workspaceSlug: string, isAdmin: boolean): NavigationEntry {
	const params = { workspaceSlug };
	const outcomes = linkOptions({ to: "/w/$workspaceSlug/learning/outcomes", params });
	return {
		id: "learning-outcomes",
		link: outcomes,
		pages: [
			{
				id: "learning-outcomes",
				tab: "Outcomes",
				link: outcomes,
				keywords: ["learning outcomes", "competencies", "skills"],
			},
			{
				id: "learning-activities",
				tab: "Activities",
				link: linkOptions({ to: "/w/$workspaceSlug/learning/activities", params }),
				keywords: ["learning activities", "exercises", "something to try"],
			},
			{
				id: "learning-resources",
				tab: "Resources",
				link: linkOptions({ to: "/w/$workspaceSlug/learning/resources", params }),
				keywords: ["learning resources", "guides", "examples", "cases"],
			},
			...(isAdmin ? learningSetupPages(workspaceSlug, { asTabs: false }) : []),
		],
	};
}

/**
 * Where an admin keeps the three lists. The catalog and its new texts open from each of them. They
 * are the tabs only for an admin who cannot open the lists that members read.
 */
function learningSetupPages(workspaceSlug: string, { asTabs }: { asTabs: boolean }) {
	const params = { workspaceSlug };
	return [
		{
			id: "learning-outcomes-setup",
			tab: asTabs ? "Outcomes" : undefined,
			link: linkOptions({ to: "/w/$workspaceSlug/admin/learning/outcomes", params }),
			keywords: ["manage learning outcomes", "competencies"],
		},
		{
			id: "learning-activities-setup",
			tab: asTabs ? "Activities" : undefined,
			link: linkOptions({ to: "/w/$workspaceSlug/admin/learning/activities", params }),
			keywords: ["manage learning activities"],
		},
		{
			id: "learning-resources-setup",
			tab: asTabs ? "Resources" : undefined,
			link: linkOptions({ to: "/w/$workspaceSlug/admin/learning/resources", params }),
			keywords: ["manage learning resources", "guides", "examples", "cases"],
		},
		{
			id: "learning-catalog",
			link: linkOptions({ to: "/w/$workspaceSlug/admin/learning/catalog", params }),
			keywords: ["learning catalog"],
		},
		{
			id: "learning-releases",
			link: linkOptions({ to: "/w/$workspaceSlug/admin/learning/releases", params }),
			keywords: ["learning catalog updates"],
		},
	] satisfies NavigationPage[];
}

/** Where an admin writes the programs of the workspace. The person's own programs lead to it. */
function manageProgramsPage(workspaceSlug: string) {
	return {
		id: "programs",
		link: linkOptions({ to: "/w/$workspaceSlug/admin/plans/programs", params: { workspaceSlug } }),
		keywords: ["manage programs", "steps", "due dates"],
	} satisfies NavigationPage;
}

/** The goals belong to the person, so the page opens also without a workspace. */
function goalsPage(workspaceSlug?: string) {
	return {
		id: "personal-goal",
		tab: "Goals",
		link: linkOptions({ to: "/our-work", search: { chromeWorkspace: workspaceSlug } }),
		keywords: ["our work", "personal goal", "preferences", "about me"],
	} satisfies NavigationPage;
}

function practiceSetupEntry(workspaceSlug: string): NavigationEntry {
	return {
		id: "practice-profile",
		link: linkOptions({ to: "/w/$workspaceSlug/admin/practices", params: { workspaceSlug } }),
		pages: sharedAdminPages(workspaceSlug).practiceSetup,
	};
}

/** The entries for an instance admin who is not a member: only the pages behind the gate. */
export function nonMemberEntries(workspaceSlug: string): NavigationEntry[] {
	const programs = manageProgramsPage(workspaceSlug);
	return [
		{ id: "your-programs", link: programs.link, pages: [programs] },
		practiceSetupEntry(workspaceSlug),
		{
			id: "learning-outcomes",
			link: linkOptions({
				to: "/w/$workspaceSlug/admin/learning/outcomes",
				params: { workspaceSlug },
			}),
			pages: learningSetupPages(workspaceSlug, { asTabs: true }),
		},
		{
			id: "teams",
			link: linkOptions({ to: "/w/$workspaceSlug/admin/members", params: { workspaceSlug } }),
			pages: sharedAdminPages(workspaceSlug).people,
		},
	];
}

/** Pages of the person, not of a workspace. */
export function accountPages(workspaceSlug?: string) {
	return [
		{
			id: "user-settings",
			link: settingsLink("menu"),
			keywords: [
				...searchableSettings.flatMap(({ label, keywords }) => [label, ...keywords]),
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
	] as const;
}
