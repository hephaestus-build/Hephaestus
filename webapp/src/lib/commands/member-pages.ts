import { linkOptions } from "@tanstack/react-router";

import type { WorkspaceListItem } from "@/api/types.gen";

export interface MemberNavigation {
	workspaceSlug: string;
	practicesEnabled: WorkspaceListItem["practicesEnabled"];
	showConversation: boolean;
}

/** The sidebar and Search use the same destinations and the same membership checks. */
export function memberPages({
	workspaceSlug,
	practicesEnabled,
	showConversation,
}: MemberNavigation) {
	const params = { workspaceSlug };
	const personal = [
		{
			id: "practice-profile",
			link: linkOptions({ to: "/w/$workspaceSlug/practice-profile", params }),
			visible: practicesEnabled,
			keywords: ["feedback", "observations"],
			// Loading feedback records the first read.
			loadWrites: true,
		},
		{
			id: "my-reviews",
			link: linkOptions({ to: "/w/$workspaceSlug/my-reviews", params }),
			visible: true,
			keywords: [],
		},
		{
			id: "activity",
			link: linkOptions({ to: "/w/$workspaceSlug/activity", params }),
			visible: true,
			keywords: ["needs you", "my work", "contributions"],
		},
		{
			id: "ask-hephaestus",
			link: linkOptions({ to: "/w/$workspaceSlug/conversation", params }),
			visible: showConversation,
			keywords: ["conversation", "question", "chat"],
			// Opening a conversation marks its answers read.
			loadWrites: true,
		},
	] as const;
	const shared = [
		{
			id: "workspace-activity",
			link: linkOptions({ to: "/w/$workspaceSlug/workspace-activity", params }),
			visible: true,
			keywords: ["team activity", "contributions", "contributors"],
		},
		{
			id: "practices-across-the-workspace",
			link: linkOptions({ to: "/w/$workspaceSlug/practices-across-the-workspace", params }),
			visible: practicesEnabled,
			keywords: ["practices across the workspace", "observations"],
		},
		{
			id: "teams",
			link: linkOptions({ to: "/w/$workspaceSlug/teams", params }),
			visible: true,
			keywords: [],
		},
	] as const;
	return {
		You: personal.filter((page) => page.visible),
		Workspace: shared.filter((page) => page.visible),
	};
}

/** The goal and sent feedback belong to the account, even before someone joins a workspace. */
export function accountPages(workspaceSlug?: string) {
	const search = { chromeWorkspace: workspaceSlug };
	return [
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
			id: "personal-goal",
			link: linkOptions({ to: "/our-work", search }),
			keywords: ["our work", "learning goal"],
		},
		{
			id: "feedback-history",
			link: linkOptions({ to: "/product-feedback", search }),
			keywords: ["reports", "bug reports", "product feedback"],
		},
	] as const;
}
