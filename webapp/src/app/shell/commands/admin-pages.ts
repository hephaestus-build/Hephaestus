import { linkOptions } from "@tanstack/react-router";

import { connectionKeywords } from "@/domain/integrations/tool-navigation";

import type { NavigationEntry } from "@/domain/navigation/navigation-entry";

/** What only the admins of a workspace run, under the heading Admin. */
export function workspaceAdminEntries({
	workspaceSlug,
	isOwner,
}: {
	workspaceSlug: string;
	isOwner: boolean;
}): NavigationEntry[] {
	const params = { workspaceSlug };
	const overview = linkOptions({
		to: "/w/$workspaceSlug/admin/practices/reviews/overview",
		params,
	});
	const reviews = linkOptions({ to: "/w/$workspaceSlug/admin/practices/reviews", params });
	const runs = linkOptions({ to: "/w/$workspaceSlug/admin/runs", params });
	const workflows = linkOptions({ to: "/w/$workspaceSlug/admin/workflows", params });
	const integrations = linkOptions({ to: "/w/$workspaceSlug/admin/integrations", params });
	const models = linkOptions({ to: "/w/$workspaceSlug/admin/models", params });
	const settings = linkOptions({ to: "/w/$workspaceSlug/admin/settings", params });
	return [
		{
			id: "practice-reviews",
			link: overview,
			pages: [
				{
					id: "practice-reviews",
					link: overview,
					keywords: ["review overview", "queue", "what the reviews did"],
				},
			],
		},
		{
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
		},
		{ id: "runs", link: runs, pages: [{ id: "runs", link: runs }] },
		{ id: "workflows", link: workflows, pages: [{ id: "workflows", link: workflows }] },
		{
			id: "integrations",
			link: integrations,
			pages: [
				{
					id: "integrations",
					link: integrations,
					keywords: ["connections", ...connectionKeywords],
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
					link: linkOptions({ to: "/w/$workspaceSlug/admin/usage", params }),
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
					keywords: ["workspace settings", "hidden people", "delete workspace"],
				},
				...(isOwner
					? [
							{
								id: "member-onboarding" as const,
								tab: "Member onboarding",
								link: linkOptions({ to: "/w/$workspaceSlug/admin/onboarding", params }),
								keywords: ["first visit"],
							},
						]
					: []),
				{
					id: "workspace-audit-log",
					tab: "Audit log",
					link: linkOptions({ to: "/w/$workspaceSlug/admin/audit", params, search: {} }),
				},
			],
		},
	];
}

/** Who reads the administration pages. The audit log is the one page that both roles open. */
export interface AdministrationReader {
	isOrganizationAdmin: boolean;
}

function auditLogPage(chromeWorkspace?: string) {
	return {
		id: "instance-audit-log",
		tab: "Audit log",
		link: linkOptions({ to: "/admin/audit", search: { chromeWorkspace, tab: "signins" } }),
	} as const;
}

/**
 * Instance administration. Its pages keep the workspace that the reader came from. An organization admin has the audit
 * log under the organization.
 */
export function instanceEntries(
	{ isOrganizationAdmin }: AdministrationReader,
	chromeWorkspace?: string,
): NavigationEntry[] {
	const search = { chromeWorkspace };
	const overview = linkOptions({ to: "/admin", search });
	const catalog = linkOptions({ to: "/admin/catalog", search });
	const models = linkOptions({ to: "/admin/models", search });
	const feedback = linkOptions({ to: "/admin/feedback", search });
	const settings = linkOptions({ to: "/admin/settings", search });
	const research = linkOptions({ to: "/admin/research", search });
	return [
		{
			id: "instance-overview",
			link: overview,
			pages: [{ id: "instance-administration", link: overview, keywords: ["overview", "server"] }],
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
					link: linkOptions({ to: "/admin/usage", search }),
					keywords: ["AI usage", "cost"],
				},
			],
		},
		{
			id: "reports",
			link: feedback,
			pages: [{ id: "reports", link: feedback, keywords: ["reports", "bug reports"] }],
		},
		{
			id: "research-datasets",
			link: research,
			pages: [{ id: "research-datasets", link: research, keywords: ["research datasets"] }],
		},
		{
			id: "instance-settings",
			link: settings,
			pages: [
				{
					id: "instance-settings",
					tab: "General",
					link: settings,
					keywords: [
						"instance settings",
						"organizations",
						"silent mode",
						"emergency stop",
						"public address",
						"email",
						"passkeys",
					],
				},
				{
					id: "provider-resource-cleanup",
					tab: "Cleanup",
					link: linkOptions({ to: "/admin/provider-resource-cleanup", search }),
					keywords: ["provider resource cleanup", "webhooks"],
				},
				...(isOrganizationAdmin ? [] : [auditLogPage(chromeWorkspace)]),
			],
		},
	];
}

export function organizationEntries(chromeWorkspace?: string): NavigationEntry[] {
	const search = { chromeWorkspace };
	const workspaces = linkOptions({ to: "/admin/workspaces", search });
	const people = linkOptions({ to: "/admin/users", search });

	const signIn = linkOptions({ to: "/admin/login-providers", search });
	return [
		{
			id: "users",
			link: people,
			pages: [
				{ id: "users", tab: "Accounts", link: people, keywords: ["users", "accounts"] },
				{
					id: "person-data",
					tab: "Data requests",
					link: linkOptions({ to: "/admin/person-data", search }),
					keywords: ["person data", "erasure", "access requests"],
				},
			],
		},

		{
			id: "instance-workspaces",
			link: workspaces,
			pages: [{ id: "instance-workspaces", link: workspaces }],
		},
		{
			id: "instance-settings",
			link: signIn,
			pages: [
				{
					id: "login-providers",
					tab: "Sign-in",
					link: signIn,
					keywords: ["sign-in providers", "login", "authentication", "SSO", "OpenID Connect"],
				},
				{
					id: "organization-apps",
					tab: "Apps",
					link: linkOptions({ to: "/admin/integration-apps", search }),
					keywords: ["integration apps", "credentials", "client secret"],
				},
				{
					id: "organization-personal-ai",
					tab: "Personal AI",
					link: linkOptions({ to: "/admin/personal-ai", search }),
					keywords: ["models", "monthly budget", "private conversations"],
				},
				auditLogPage(chromeWorkspace),
			],
		},
	];
}

const organizationPaths = new Set<string | undefined>(
	organizationEntries().flatMap((entry) => entry.pages.map((page) => page.link.to)),
);

/** Whether the page stands under the organization for this reader, and not under the instance. */
export function organizationPage(pathname: string, { isOrganizationAdmin }: AdministrationReader) {
	const path = pathname.replace(/\/$/u, "");
	return organizationPaths.has(path) && (isOrganizationAdmin || path !== auditLogPage().link.to);
}
