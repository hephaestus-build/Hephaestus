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
		heading: "Your settings",
		mustReach: [
			"Personal admin protection",
			"Comments on your work",
			"Your product feedback updates",
			"Workspace connection alerts",
			"New product feedback",
		],
	},
	"/_authenticated/product-feedback": {
		url: "/product-feedback",
		heading: "Product feedback you sent",
	},
	"/_authenticated/our-work": { url: "/our-work", heading: "Personal goal" },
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
	"/_authenticated/admin/": { url: "/admin", heading: "Overview" },
	"/_authenticated/admin/catalog/": {
		url: "/admin/catalog",
		heading: "Practice catalog",
 },
 "/_authenticated/admin/catalog/manage": { url: "/admin/catalog/manage", heading: "Manage practice catalog",
		mustReach: ["Include Keep changes small for workspaces", "Include Retired work for workspaces"],
	},
	"/_authenticated/admin/workspaces/access": {
		url: "/admin/workspaces/access",
		heading: "Workspaces",
	},
	"/_authenticated/admin/workspaces/": { url: "/admin/workspaces", heading: "Workspaces" },
	"/_authenticated/admin/workspaces/$workspaceId": { url: "/admin/workspaces/1", heading: "Acme" },
	"/_authenticated/admin/feedback/": { url: "/admin/feedback", heading: "Product feedback" },
	"/_authenticated/admin/feedback/destinations": {
		url: "/admin/feedback/destinations",
		heading: "Product feedback",
	},
	"/_authenticated/admin/settings/sign-in": {
		url: "/admin/settings/sign-in",
		heading: "Settings",
		mustReach: ["GitHub", "University login"],
	},
	"/_authenticated/admin/settings/audit": { url: "/admin/settings/audit", heading: "Settings" },
	"/_authenticated/admin/settings/models": {
		url: "/admin/settings/models",
		heading: "Settings",
		mustReach: ["Spare provider"],
	},
	"/_authenticated/admin/settings/usage": { url: "/admin/settings/usage", heading: "Settings" },
	"/_authenticated/admin/people/requests": { url: "/admin/people/requests", heading: "People" },
	"/_authenticated/admin/people/manage": {url:"/admin/people/manage",heading:"Manage people"},
"/_authenticated/admin/people/": { url: "/admin/people", heading: "People" },
	"/_authenticated/admin/research": { url: "/admin/research", heading: "Research" },
	"/_authenticated/admin/settings/": {
		url: "/admin/settings",
		heading: "Settings",
		mustReach: ["Allow public activity pages", "Publish Hephaestus in numbers"],
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

const INSTANCE_REDIRECT_IDS = new Set([
	"/_authenticated/admin/audit",
	"/_authenticated/admin/failed-events",
	"/_authenticated/admin/github-installations",
	"/_authenticated/admin/login-providers",
	"/_authenticated/admin/person-data",
	"/_authenticated/admin/provider-resource-cleanup",
	"/_authenticated/admin/models/",
"/_authenticated/admin/models/usage",
"/_authenticated/admin/usage",
	"/_authenticated/admin/users",
]);

const WORKSPACE_SETTING_SWITCHES = ["Publish the page", "Allow search engines"];

export const WORKSPACE_ADMIN_ROUTES = {
	"/_authenticated/w/$workspaceSlug/settings/": {
		url: "/w/acme/settings",
		heading: "Workspace settings",
		mustReach: WORKSPACE_SETTING_SWITCHES,
	},
	"/_authenticated/w/$workspaceSlug/settings/audit": {
		url: "/w/acme/settings/audit",
		heading: "Workspace settings",
	},
	"/_authenticated/w/$workspaceSlug/integrations/": {
		url: "/w/acme/integrations",
		heading: "Integrations",
	},
	"/_authenticated/w/$workspaceSlug/integrations/github": {
		url: "/w/acme/integrations/github",
		heading: "GitHub",
	},
	"/_authenticated/w/$workspaceSlug/integrations/slack": {
		url: "/w/acme/integrations/slack",
		heading: "Slack",
	},
	"/_authenticated/w/$workspaceSlug/integrations/outline": {
		url: "/w/acme/integrations/outline",
		heading: "Outline",
	},
	"/_authenticated/w/$workspaceSlug/integrations/failed-events": {
		url: "/w/acme/integrations/failed-events",
		heading: "Failed events",
	},
	"/_authenticated/w/$workspaceSlug/admin/members": {
		url: "/w/acme/admin/members",
		heading: "People",
	},
	"/_authenticated/w/$workspaceSlug/models/": {
		url: "/w/acme/models",
		heading: "AI models",
	},
	"/_authenticated/w/$workspaceSlug/settings/security": {
		url: "/w/acme/settings/security",
		mustReach: ["Require admin passkeys"],
		heading: "Workspace settings",
	},
	"/_authenticated/w/$workspaceSlug/admin/team-projects": {
		url: "/w/acme/admin/team-projects",
		heading: "Team projects",
	},
	"/_authenticated/w/$workspaceSlug/admin/mentoring-plans/": {
		url: "/w/acme/admin/mentoring-plans",
		heading: "Mentoring",
	},
	"/_authenticated/w/$workspaceSlug/admin/mentoring-plans/$planId": {
		url: `/w/acme/admin/mentoring-plans/${MENTORING_PLAN_ID}`,
		heading: "Final project plan",
		parts: 3,
	},
	"/_authenticated/w/$workspaceSlug/admin/teams": {
		url: "/w/acme/admin/teams",
		heading: "People",
	},
	"/_authenticated/w/$workspaceSlug/models/usage": {
		url: "/w/acme/models/usage",
		heading: "AI models",
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

/** The pages that differ in a workspace that follows a GitLab group. */
export const GITLAB_WORKSPACE_ROUTES = {
	"/_authenticated/w/$workspaceSlug/integrations/gitlab": {
		url: `/w/${GITLAB_WORKSPACE}/integrations/gitlab`,
		heading: "GitLab",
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
		heading: "Reviews",
		parts: 12,
		mustReach: [
			"Workspace feedback mode",
			"Post on the work for the workspace",
			"Feedback mode for Code quality",
			"Feedback mode for Decisions are written down",
			"Send feedback",
			// Behind the closed "Automated review" tab.
			"Start practice reviews",
			"Start from work activity",
			"Start requested reviews",
		],
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

export const PRACTICE_ADMIN_ROUTES = {
	"/_authenticated/w/$workspaceSlug/admin/practices/": {
		url: "/w/acme/admin/practices",
		heading: "Practice setup",
		mustReach: ["Show Code quality on Practices pages"],
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/releases": {
		url: "/w/acme/admin/practices/releases",
		heading: "Catalog updates",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/": {
		url: "/w/acme/admin/practices/reviews",
		heading: "Reviews",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/overview": {
		url: "/w/acme/admin/practices/reviews/overview",
		heading: "Reviews",
	},
	"/_authenticated/w/$workspaceSlug/overview": {
		url: "/w/acme/overview",
		heading: "Overview",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/feedback": {
		url: "/w/acme/admin/practices/reviews/feedback",
		heading: "Mentoring",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/problems": {
		url: "/w/acme/admin/practices/reviews/problems",
		heading: "Reviews",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/results": {
		url: "/w/acme/admin/practices/reviews/results",
		heading: "Reviews",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews_/$reviewId/report": {
		url: `/w/acme/admin/practices/reviews/${COMPLETE_REVIEW.id}/report`,
		// The page's heading is the repository of the review that the fixtures serve for this id.
		heading: COMPLETE_REVIEW.item.label,
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

const PROJECT_REVIEWS_URL = `/w/acme/team-projects/${TEAM_PROJECT_ID}/reviews`;

export const MEMBER_ROUTES = {
	"/_authenticated/w/$workspaceSlug/mentoring-plans": {
		url: "/w/acme/mentoring-plans",
		heading: "Mentoring plans",
	},
	"/_authenticated/w/$workspaceSlug/conversation": {
		url: "/w/acme/conversation",
		heading: "Ask Hephaestus",
		mustReach: [/^Helpful \(/u, /^Not helpful \(/u],
	},
	"/_authenticated/w/$workspaceSlug/example": {
		url: "/w/acme/example",
		heading: "Example: from feedback to its evidence",
	},
	"/_authenticated/w/$workspaceSlug/feedback/$itemId": {
		url: "/w/acme/feedback/101",
		heading: "Your feedback on this work",
	},
	"/_authenticated/w/$workspaceSlug/my-reviews": {
		url: "/w/acme/my-reviews",
		heading: "Work",
	},
	"/_authenticated/w/$workspaceSlug/onboarding": {
		url: "/w/acme/onboarding",
		heading: "Your AI choice",
	},
	"/_authenticated/w/$workspaceSlug/practices": {
		url: "/w/acme/practices?view=yours",
		heading: "Practices",
	},
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/": {
		url: `/w/acme/team-projects/${TEAM_PROJECT_ID}`,
		heading: "Team Wayfinding",
	},
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/": {
		url: PROJECT_REVIEWS_URL,
		heading: "\u2068Journey map\u2069, version 1",
	},
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId/": {
		url: `${PROJECT_REVIEWS_URL}/${TEAM_REVIEW_ID}`,
		heading: "\u2068Journey map\u2069, version 1",
	},
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId/coverage": {
		url: `${PROJECT_REVIEWS_URL}/${TEAM_REVIEW_ID}/coverage`,
		heading: "What this review covered",
	},
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/versions/$versionId": {
		url: `/w/acme/team-projects/${TEAM_PROJECT_ID}/versions/${TEAM_VERSION_ID}`,
		heading: "\u2068Journey map\u2069, version 1",
	},
	"/_authenticated/w/$workspaceSlug/people": {
		url: "/w/acme/people",
		heading: "People",
	},
	"/_authenticated/w/$workspaceSlug/work": {
		url: "/w/acme/work?view=yours",
		heading: "Work",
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
	const { options } = route;
	if (
		isRecord(options) &&
		isRecord(options.staticData) &&
		options.staticData.redirectOnly === true
	) {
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
	return pageIds(routeTree).filter(
		(id) => id.startsWith("/_authenticated/") && !INSTANCE_REDIRECT_IDS.has(id),
	);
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
