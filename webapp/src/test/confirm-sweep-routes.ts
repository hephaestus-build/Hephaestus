import { createRouter } from "@tanstack/react-router";

import { COMPLETE_REVIEW } from "@/areas/reviews/admin/practice-reviews/report/fixtures";
import { commandList } from "@/lib/commands/command-list";
import { isRecord } from "@/lib/is-record";
import { openablePages } from "@/lib/page-tools/openable-pages";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { type FileRoutesById, routeTree } from "@/routeTree.gen";
import type { SweptRoute } from "@/test/confirm-sweep";
import {
	GITLAB_WORKSPACE,
	JOIN_ARRIVAL,
	MCP_REQUEST,
	MENTORING_PLAN_ID,
	seedJoinLink,
	PAIRING_REQUEST,
	TEAM_PROJECT_ID,
	TEAM_REVIEW_ID,
	TEAM_VERSION_ID,
} from "@/test/confirm-sweep-fixtures";
import { testQueryClient } from "@/test/router-harness";

type RouteId = keyof FileRoutesById;

/**
 * Every signed-in page, by its route, in the groups that the confirm sweep files render (ADR 0170
 * § Confirmation). A group is one test file, so the files run in parallel. Each page that a new route
 * adds belongs in one group: `-confirm-sweep-account-route.test.tsx` fails until it is.
 */
export const ACCOUNT_ROUTES = {
	"/_authenticated/settings": {
		url: "/settings",
		heading: "User settings",
		mustReach: [
			"Personal admin protection",
			"Comments on your work",
			"Your product feedback updates",
			"Workspace connection alerts",
			"New product feedback",
		],
	},
	"/_authenticated/product-feedback": { url: "/product-feedback", heading: "Your reports" },
	"/_authenticated/our-work": { url: "/our-work", heading: "Our work" },
	"/_authenticated/integrations": {
		url: "/integrations",
		heading: "Open an integration from workspace administration",
	},
	"/_authenticated/workspaces/new/": { url: "/workspaces/new", heading: "Create workspace" },
	"/_authenticated/workspaces/new/github": {
		url: "/workspaces/new/github",
		heading: "Connect GitHub",
	},
	"/_authenticated/workspaces/new/gitlab": {
		url: "/workspaces/new/gitlab",
		// The form has this heading. Without a GitLab server or a linked account, the page has another.
		heading: "Connect to GitLab",
	},
	"/_authenticated/mcp/authorize": {
		url: `/mcp/authorize?request=${MCP_REQUEST}`,
		heading: "Connect an MCP client",
	},
	"/_authenticated/join/$workspaceSlug/confirm": {
		url: `/join/acme/confirm?arrival=${JOIN_ARRIVAL}`,
		heading: "Join a team project",
		seed: seedJoinLink,
	},
	"/_authenticated/pair": { url: `/pair?request=${PAIRING_REQUEST}`, heading: "Connect an editor" },
	"/_authenticated/verify-passkey": {
		url: "/verify-passkey",
		heading: "Confirm with your passkey",
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

export const INSTANCE_ROUTES = {
	"/_authenticated/admin/": { url: "/admin", heading: "Instance overview" },
	"/_authenticated/admin/audit": { url: "/admin/audit", heading: "Audit log" },
	"/_authenticated/admin/catalog/": {
		url: "/admin/catalog",
		heading: "Practice catalog",
		mustReach: ["Include Keep changes small for workspaces", "Include Retired work for workspaces"],
	},
	"/_authenticated/admin/failed-events": {
		url: "/admin/failed-events",
		heading: "Failed events",
	},
	"/_authenticated/admin/feedback": { url: "/admin/feedback", heading: "Product feedback" },
	"/_authenticated/admin/github-installations": {
		url: "/admin/github-installations",
		heading: "GitHub installations",
	},
	"/_authenticated/admin/login-providers": {
		url: "/admin/login-providers",
		heading: "Login providers",
		mustReach: ["Disable GitHub", "Enable University login"],
	},
	"/_authenticated/admin/models": {
		url: "/admin/models",
		heading: "AI models",
		mustReach: ["Spare provider"],
	},
	"/_authenticated/admin/person-data": { url: "/admin/person-data", heading: "Person data" },
	"/_authenticated/admin/provider-resource-cleanup": {
		url: "/admin/provider-resource-cleanup",
		heading: "Provider resource cleanup",
	},
	"/_authenticated/admin/research": { url: "/admin/research", heading: "Research datasets" },
	"/_authenticated/admin/settings": {
		url: "/admin/settings",
		heading: "Instance settings",
		mustReach: [
			"Allow public activity pages",
			"Publish Hephaestus in numbers",
			"Personal admin protection",
		],
	},
	"/_authenticated/admin/usage": { url: "/admin/usage", heading: "AI usage" },
	"/_authenticated/admin/users": { url: "/admin/users", heading: "Users" },
	"/_authenticated/admin/workspaces": { url: "/admin/workspaces", heading: "Workspaces" },
} satisfies Partial<Record<RouteId, SweptRoute>>;

const WORKSPACE_SETTING_SWITCHES = [
	"Publish the page",
	"Allow search engines",
	"Require admin passkeys",
];

export const WORKSPACE_ADMIN_ROUTES = {
	"/_authenticated/w/$workspaceSlug/admin/": {
		url: "/w/acme/admin",
		heading: "Workspace settings",
		mustReach: WORKSPACE_SETTING_SWITCHES,
	},
	"/_authenticated/w/$workspaceSlug/admin/settings": {
		url: "/w/acme/admin/settings",
		heading: "Workspace settings",
		mustReach: WORKSPACE_SETTING_SWITCHES,
	},
	"/_authenticated/w/$workspaceSlug/admin/audit": {
		url: "/w/acme/admin/audit",
		heading: "Audit log",
	},
	"/_authenticated/w/$workspaceSlug/admin/integrations/": {
		url: "/w/acme/admin/integrations",
		heading: "Integrations",
	},
	"/_authenticated/w/$workspaceSlug/admin/integrations/scm": {
		url: "/w/acme/admin/integrations/scm",
		heading: "Source control",
	},
	"/_authenticated/w/$workspaceSlug/admin/integrations/slack": {
		url: "/w/acme/admin/integrations/slack",
		heading: "Slack",
	},
	"/_authenticated/w/$workspaceSlug/admin/integrations/outline": {
		url: "/w/acme/admin/integrations/outline",
		heading: "Outline",
	},
	"/_authenticated/w/$workspaceSlug/admin/integrations/failed-events": {
		url: "/w/acme/admin/integrations/failed-events",
		heading: "Failed events",
	},
	"/_authenticated/w/$workspaceSlug/admin/members": {
		url: "/w/acme/admin/members",
		heading: "Members",
	},
	"/_authenticated/w/$workspaceSlug/admin/models": {
		url: "/w/acme/admin/models",
		heading: "AI models",
	},
	"/_authenticated/w/$workspaceSlug/admin/onboarding": {
		url: "/w/acme/admin/onboarding",
		heading: "Member onboarding",
	},
	"/_authenticated/w/$workspaceSlug/admin/team-projects": {
		url: "/w/acme/admin/team-projects",
		heading: "Team projects",
	},
	"/_authenticated/w/$workspaceSlug/admin/mentoring-plans/": {
		url: "/w/acme/admin/mentoring-plans",
		heading: "Mentoring Plans",
	},
	"/_authenticated/w/$workspaceSlug/admin/mentoring-plans/$planId": {
		url: `/w/acme/admin/mentoring-plans/${MENTORING_PLAN_ID}`,
		heading: "Final project plan",
		parts: 3,
	},
	"/_authenticated/w/$workspaceSlug/admin/teams": {
		url: "/w/acme/admin/teams",
		heading: "Team setup",
	},
	"/_authenticated/w/$workspaceSlug/admin/usage": {
		url: "/w/acme/admin/usage",
		heading: "AI usage",
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

/** The pages that differ in a workspace that follows a GitLab group. */
export const GITLAB_WORKSPACE_ROUTES = {
	"/_authenticated/w/$workspaceSlug/admin/integrations/scm": {
		url: `/w/${GITLAB_WORKSPACE}/admin/integrations/scm`,
		heading: "Source control",
		mustReach: ["Projects to follow"],
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

/**
 * Review settings lists a feedback mode for every practice, so it has the most controls of any page.
 * Its own file sweeps them in shares, which a test shard can run apart from the other practice pages.
 */
export const PRACTICE_REVIEW_ROUTES = {
	"/_authenticated/w/$workspaceSlug/admin/practices/review": {
		url: "/w/acme/admin/practices/review",
		heading: "Review settings",
		parts: 12,
		mustReach: [
			"Workspace feedback mode",
			"Post on the work for the workspace",
			"Feedback mode for Code quality",
			"Feedback mode for Decisions are written down",
			"Send feedback",
			"Post feedback after merge",
			// Behind the closed "Automated review" tab.
			"Start practice reviews",
			"Start from work activity",
			"Start requested reviews",
			"Time between reviews (minutes)",
		],
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

export const PRACTICE_ADMIN_ROUTES = {
	"/_authenticated/w/$workspaceSlug/admin/practices/": {
		url: "/w/acme/admin/practices",
		heading: "Practice setup",
		mustReach: ["Show Code quality on practice profiles"],
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/releases": {
		url: "/w/acme/admin/practices/releases",
		heading: "Catalog updates",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/": {
		url: "/w/acme/admin/practices/reviews",
		heading: "Practice reviews",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/overview": {
		url: "/w/acme/admin/practices/reviews/overview",
		heading: "Practice reviews",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/feedback": {
		url: "/w/acme/admin/practices/reviews/feedback",
		heading: "Practice reviews",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/problems": {
		url: "/w/acme/admin/practices/reviews/problems",
		heading: "Practice reviews",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/results": {
		url: "/w/acme/admin/practices/reviews/results",
		heading: "Practice reviews",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews_/$reviewId/report": {
		url: `/w/acme/admin/practices/reviews/${COMPLETE_REVIEW.id}/report`,
		// The page's heading is the repository of the review that the fixtures serve for this id.
		heading: COMPLETE_REVIEW.item.label,
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

const PROJECT_REVIEWS_URL = `/w/acme/team-projects/${TEAM_PROJECT_ID}/reviews`;

/** Opening it marks the conversation as read, and its code loads after the page. */
const CONVERSATION_DRAWER = "Ask Hephaestus, new answer";

export const MEMBER_ROUTES = {
	"/_authenticated/w/$workspaceSlug/activity": {
		url: "/w/acme/activity",
		heading: "Activity",
		mustReach: [CONVERSATION_DRAWER],
	},
	"/_authenticated/w/$workspaceSlug/mentoring-plans": {
		url: "/w/acme/mentoring-plans",
		heading: "Your Mentoring Plans",
		mustReach: [CONVERSATION_DRAWER],
	},
	"/_authenticated/w/$workspaceSlug/conversation": {
		url: "/w/acme/conversation",
		heading: "Ask Hephaestus",
		mustReach: [/^Helpful \(/u, /^Not helpful \(/u],
	},
	"/_authenticated/w/$workspaceSlug/example": {
		url: "/w/acme/example",
		heading: "Example: from feedback to its evidence",
		mustReach: [CONVERSATION_DRAWER],
	},
	"/_authenticated/w/$workspaceSlug/feedback/$itemId": {
		url: "/w/acme/feedback/101",
		heading: "Your feedback on this work",
		mustReach: [CONVERSATION_DRAWER],
	},
	"/_authenticated/w/$workspaceSlug/onboarding": {
		url: "/w/acme/onboarding",
		heading: "Your AI choice",
		mustReach: [CONVERSATION_DRAWER],
	},
	"/_authenticated/w/$workspaceSlug/practice-profile": {
		url: "/w/acme/practice-profile",
		heading: "Practice profile",
		mustReach: [CONVERSATION_DRAWER],
	},
	"/_authenticated/w/$workspaceSlug/practices-across-the-workspace": {
		url: "/w/acme/practices-across-the-workspace",
		heading: "Practices across the workspace",
		mustReach: [CONVERSATION_DRAWER],
	},
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/": {
		url: `/w/acme/team-projects/${TEAM_PROJECT_ID}`,
		heading: "Team Wayfinding",
		mustReach: [CONVERSATION_DRAWER],
	},
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/": {
		url: PROJECT_REVIEWS_URL,
		heading: "\u2068Journey map\u2069, version 1",
		mustReach: [CONVERSATION_DRAWER, "Your question", "Decision", "Note"],
	},
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId/": {
		url: `${PROJECT_REVIEWS_URL}/${TEAM_REVIEW_ID}`,
		heading: "\u2068Journey map\u2069, version 1",
		mustReach: [CONVERSATION_DRAWER, "Your question", "Decision", "Note"],
	},
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId/coverage": {
		url: `${PROJECT_REVIEWS_URL}/${TEAM_REVIEW_ID}/coverage`,
		heading: "What this review covered",
		mustReach: [CONVERSATION_DRAWER],
	},
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/versions/$versionId": {
		url: `/w/acme/team-projects/${TEAM_PROJECT_ID}/versions/${TEAM_VERSION_ID}`,
		heading: "\u2068Journey map\u2069, version 1",
		mustReach: [CONVERSATION_DRAWER],
	},
	"/_authenticated/w/$workspaceSlug/teams/": {
		url: "/w/acme/teams",
		heading: "Teams",
		mustReach: [CONVERSATION_DRAWER],
	},
	"/_authenticated/w/$workspaceSlug/workspace-activity": {
		url: "/w/acme/workspace-activity",
		heading: "Workspace activity",
		mustReach: [CONVERSATION_DRAWER],
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

/** Every swept route, for the check that no signed-in page is left out. */
export const SWEPT_ROUTE_IDS: readonly string[] = [
	ACCOUNT_ROUTES,
	INSTANCE_ROUTES,
	WORKSPACE_ADMIN_ROUTES,
	GITLAB_WORKSPACE_ROUTES,
	PRACTICE_ADMIN_ROUTES,
	PRACTICE_REVIEW_ROUTES,
	MEMBER_ROUTES,
].flatMap((group) => Object.keys(group));

/** The ids of the routes under `route` that render a page, not a layout around other routes. */
function pageIds(route: unknown): string[] {
	if (!isRecord(route) || typeof route.id !== "string") {
		return [];
	}
	const { children } = route;
	const nested = isRecord(children) || Array.isArray(children) ? Object.values(children) : [];
	return nested.length === 0 ? [route.id] : nested.flatMap(pageIds);
}

/** Every page that only a signed-in person reaches, by its route id. */
export function signedInPageIds(): string[] {
	// A router gives each route its id.
	createRouter({
		...ROUTER_SEARCH,
		routeTree,
		context: { queryClient: testQueryClient(), auth: undefined },
	});
	return pageIds(routeTree).filter((id) => id.startsWith("/_authenticated/"));
}

const ALL_SWEPT_ROUTES: readonly SweptRoute[] = [
	ACCOUNT_ROUTES,
	INSTANCE_ROUTES,
	WORKSPACE_ADMIN_ROUTES,
	GITLAB_WORKSPACE_ROUTES,
	PRACTICE_ADMIN_ROUTES,
	PRACTICE_REVIEW_ROUTES,
	MEMBER_ROUTES,
].flatMap((group) => Object.values<SweptRoute>(group));

/** A page that `open_page` opens, at the link that its command produces. */
export interface OpenablePage extends SweptRoute {
	/** The command's id and label, which name the page in a failure. */
	name: string;
}

/**
 * Every page that `open_page` can open (ADR 0170 decision 7), for an instance admin who owns the
 * workspace `acme` and for a member of it, at the link that each command produces, with its search.
 * The heading comes from the sweep's own route tables, so a page lists its heading once.
 */
export function openablePageRoutes(): OpenablePage[] {
	const router = createRouter({
		...ROUTER_SEARCH,
		routeTree,
		context: { queryClient: testQueryClient(), auth: undefined },
	});
	const activeWorkspace = { workspaceSlug: "acme", practicesEnabled: true };
	const roles = [
		{ isAdmin: true, isOwner: true, isAppAdmin: true },
		{ isAdmin: false, isOwner: false, isAppAdmin: false },
	];
	const pages = new Map<string, OpenablePage>();
	for (const role of roles) {
		const commands = commandList({
			workspaces: [{ workspaceSlug: "acme", displayName: "Acme" }],
			activeWorkspace,
			showConversation: true,
			...role,
		});
		for (const { id } of openablePages(commands, "acme")) {
			const command = commands.find((each) => each.kind === "page" && each.id === id);
			if (command?.kind !== "page") {
				continue;
			}
			const { href, pathname } = router.buildLocation(command.link);
			const swept = ALL_SWEPT_ROUTES.find(
				({ url }) => new URL(url, "http://localhost").pathname === pathname,
			);
			if (swept === undefined) {
				throw new Error(`${href}: the command "${id}" opens a page that no sweep group renders.`);
			}
			pages.set(href, { name: `${command.label} (${id})`, url: href, heading: swept.heading });
		}
	}
	return [...pages.values()];
}
