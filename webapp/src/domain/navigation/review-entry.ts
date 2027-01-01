import { linkOptions } from "@tanstack/react-router";
import type { NavigationEntry } from "./navigation-entry";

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
				keywords: ["checks"],
			},
			{
				id: "review-problems",
				tab: "Findings",
				link: linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews/problems", params }),
				keywords: ["problems"],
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
				keywords: [
					"review settings",
					"scope",
					"automatic reviews",
					"feedback mode",
					"pause feedback",
				],
			},
		],
	};
}
