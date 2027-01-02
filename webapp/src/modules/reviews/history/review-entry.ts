import { linkOptions } from "@tanstack/react-router";
import type { NavigationEntry } from "@/domain/navigation/navigation-entry";

export function reviewEntry(workspaceSlug: string): NavigationEntry {
	const params = { workspaceSlug };
	const reviews = linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews", params });
	return {
		id: "all-reviews",
		link: reviews,
		pages: [
			{
				id: "all-reviews",
				tab: "All reviews",
				link: reviews,
				keywords: ["practice reviews", "Hephaestus reviews"],
			},
			{
				id: "review-checks",
				tab: "Checks",
				link: linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews/checks", params }),
				keywords: ["questions", "answers"],
			},
			{
				id: "review-findings",
				tab: "Findings",
				link: linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews/findings", params }),
				keywords: ["findings", "problems", "strengths"],
			},
			{
				id: "sent-feedback",
				tab: "Feedback",
				link: linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews/feedback", params }),
				keywords: ["sent feedback", "delivery", "comments"],
			},
			{
				id: "review-settings",
				tab: "Settings",
				link: linkOptions({ to: "/w/$workspaceSlug/admin/practices/review", params, search: {} }),
				keywords: ["review settings", "scope", "automatic reviews"],
			},
		],
	};
}
