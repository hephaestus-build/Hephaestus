import { linkOptions } from "@tanstack/react-router";

import type { NavigationEntry } from "./navigation-entry";

/** What only the admins of a workspace run, under the heading Admin. */
export function workspaceAdminEntries({
	workspaceSlug,
}: {
	workspaceSlug: string;
	isOwner: boolean;
}): NavigationEntry[] {
	const params = { workspaceSlug };
	const overview = linkOptions({ to: "/w/$workspaceSlug/overview", params });
	const reviews = linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews/overview", params });
	const feedback = linkOptions({
		to: "/w/$workspaceSlug/admin/practices/reviews/feedback",
		params,
	});
	const integrations = linkOptions({ to: "/w/$workspaceSlug/integrations", params });
	const models = linkOptions({ to: "/w/$workspaceSlug/models", params });
	const settings = linkOptions({ to: "/w/$workspaceSlug/settings", params });
	return [
		{
			id: "workspace-overview",
			link: overview,
			pages: [{ id: "workspace-overview", link: overview }],
		},
		{
			id: "practice-reviews",
			link: reviews,
			pages: [
				{
					id: "practice-reviews",
					tab: "Overview",
					link: reviews,
					keywords: ["practice reviews", "Hephaestus reviews"],
				},
				{
					id: "all-reviews",
					tab: "All reviews",
					link: linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews", params }),
				},
				{
					id: "review-observations",
					tab: "Observations",
					link: linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews/results", params }),
					keywords: ["results"],
				},
				{
					id: "review-problems",
					tab: "Problems",
					link: linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews/problems", params }),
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
		},
		{
			id: "sent-feedback",
			link: feedback,
			pages: [
				{
					id: "sent-feedback",
					tab: "Feedback",
					link: feedback,
					keywords: ["mentoring", "sent feedback", "delivery", "comments"],
				},
				{
					id: "mentoring-plans",
					tab: "Plans",
					link: linkOptions({ to: "/w/$workspaceSlug/admin/mentoring-plans", params }),
					keywords: ["manage mentoring plans", "plan", "milestones"],
				},
			],
		},
		{
			id: "integrations",
			link: integrations,
			pages: [
				{
					id: "integrations",
					link: integrations,
					keywords: ["connections", "GitHub", "GitLab", "Slack", "Outline"],
				},
			],
		},
		{
			id: "workspace-ai-models",
			link: models,
			pages: [
				{ id: "workspace-ai-models", tab: "Models", link: models, keywords: ["provider"] },
				{
					id: "workspace-ai-usage",
					tab: "Usage and budget",
					link: linkOptions({ to: "/w/$workspaceSlug/models/usage", params }),
					keywords: ["AI usage", "cost"],
				},
			],
		},
		{
			id: "workspace-settings",
			link: settings,
			pages: [
				{
					id: "workspace-settings",
					tab: "General",
					link: settings,
					keywords: ["workspace settings", "hidden people", "public activity", "delete workspace"],
				},
				{
					id: "member-onboarding",
					link: linkOptions({ to: "/w/$workspaceSlug/settings", params, hash: "first-visit" }),
					keywords: ["first visit"],
				},
				{
					id: "workspace-security",
					tab: "Security",
					link: linkOptions({ to: "/w/$workspaceSlug/settings/security", params }),
					keywords: ["passkeys", "AI clients"],
				},
				{
					id: "workspace-audit-log",
					tab: "Audit log",
					link: linkOptions({ to: "/w/$workspaceSlug/settings/audit", params, search: {} }),
				},
			],
		},
	];
}

/** Instance administration. Its pages keep the workspace that the reader came from. */
export function instanceEntries(chromeWorkspace?: string, showResearch = false): NavigationEntry[] {
	const search = { chromeWorkspace };
	const overview = linkOptions({ to: "/admin", search });
	const workspaces = linkOptions({ to: "/admin/workspaces", search });
	const people = linkOptions({ to: "/admin/people", search });
	const catalog = linkOptions({ to: "/admin/catalog", search });
	const models = linkOptions({ to: "/admin/models", search });
	const feedback = linkOptions({ to: "/admin/feedback", search });
	const settings = linkOptions({ to: "/admin/settings", search });
	const research = linkOptions({ to: "/admin/research", search });
	return [
		{
			id: "instance-overview",
			link: overview,
			pages: [
				{
					id: "instance-administration",
					link: overview,
					keywords: ["overview", "server", "silent mode"],
				},
			],
		},
		{
			id: "instance-workspaces",
			link: workspaces,
			pages: [
				{ id: "instance-workspaces", tab: "All", link: workspaces },
				{
					id: "workspace-service-access",
					tab: "Access to services",
					link: linkOptions({ to: "/admin/workspaces/access", search }),
					keywords: [
						"GitHub installations",
						"failed events",
						"replay",
						"webhook",
						"provider resource cleanup",
					],
				},
			],
		},
		{
			id: "users",
			link: people,
			pages: [
				{ id: "users", tab: "Accounts", link: people, keywords: ["users", "accounts"] },
				{
					id: "person-data",
					tab: "Data requests",
					link: linkOptions({ to: "/admin/people/requests", search }),
					keywords: ["person data", "erasure", "access requests"],
				},
			],
		},
		{
			id: "practice-catalog",
			link: catalog,
			pages: [{ id: "practice-catalog", link: catalog }],
		},
		{
			id: "instance-ai-models",
			link: models,
			pages: [
				{ id: "instance-ai-models", tab: "Models", link: models, keywords: ["provider"] },
				{
					id: "instance-ai-usage",
					tab: "Usage and budget",
					link: linkOptions({ to: "/admin/models/usage", search }),
					keywords: ["AI usage", "cost"],
				},
			],
		},
		{
			id: "reports",
			link: feedback,
			pages: [
				{ id: "reports", tab: "Messages", link: feedback, keywords: ["reports", "bug reports"] },
				{
					id: "feedback-destinations",
					tab: "Where they go",
					link: linkOptions({ to: "/admin/feedback/destinations", search }),
				},
			],
		},
		{
			id: "instance-settings",
			link: settings,
			pages: [
				{
					id: "instance-settings",
					tab: "General",
					link: settings,
					keywords: ["instance settings", "public address", "email"],
				},
				{
					id: "login-providers",
					tab: "Sign-in",
					link: linkOptions({ to: "/admin/settings/sign-in", search }),
					keywords: ["sign-in providers", "login", "authentication", "SSO", "OpenID Connect"],
				},
				{
					id: "instance-audit-log",
					tab: "Audit log",
					link: linkOptions({ to: "/admin/settings/audit", search: { ...search, tab: "signins" } }),
				},
			],
		},
		...(showResearch
			? [
					{
						id: "research-datasets" as const,
						link: research,
						pages: [
							{ id: "research-datasets" as const, link: research, keywords: ["research datasets"] },
						],
					},
				]
			: []),
	];
}
