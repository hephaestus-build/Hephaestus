import { createRouter } from "@tanstack/react-router";

import { openablePages } from "@/app/browser-tools/openable-pages";
import { commandList } from "@/app/shell/commands/command-list";
import { refText } from "@/domain/items/ladder";
import { isRecord } from "@/lib/is-record";
import { isolated } from "@/lib/isolate-text";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { type FileRoutesById, routeTree } from "@/routeTree.gen";
import { openProfileReviewDetail } from "@/stories/profile-reviews-story-mock-data";
import type { SweptRoute } from "@/test/confirm-sweep";
import {
	DIRECTORY_PERSON,
	GITLAB_WORKSPACE,
	MCP_REQUEST,
	PROGRAM_ID,
	PAIRING_REQUEST,
	RUN_ADDRESS,
	WORK_ITEM_DETAIL,
} from "@/test/confirm-sweep-fixtures";
import { testQueryClient } from "@/test/router-harness";

type RouteId = keyof FileRoutesById;

/**
 * Every signed-in page, by its route, in the groups that the confirm sweep files render (ADR 0170
 * § Confirmation). A group is one test file, so the files run in parallel. Each page that a new route
 * adds belongs in one group: `-confirm-sweep-account-route.test.tsx` fails until it is.
 */
export const ACCOUNT_ROUTES = {
	"/_authenticated/settings/": { url: "/settings", heading: "Settings", level: 2 },
	"/_authenticated/settings/$section": {
		url: "/settings/security",
		heading: "Settings",
		level: 2,
		mustReach: ["Personal admin protection"],
	},
	"/_authenticated/figma/access": { url: "/figma/access", heading: "Mentoring" },
	"/_authenticated/our-work": { url: "/our-work", heading: "Goals and preferences" },
	"/_authenticated/integrations": {
		url: "/integrations",
		heading: "Open an integration from workspace administration",
	},
	"/_authenticated/workspaces/new/": { url: "/workspaces/new", heading: "Create workspace" },
	"/_authenticated/mcp/authorize": {
		url: `/mcp/authorize?request=${MCP_REQUEST}`,
		heading: `Allow ${isolated("Claude Code")} to access ${isolated("Acme")}?`,
	},
	"/_authenticated/join/$workspaceSlug/confirm": {
		url: "/join/acme/confirm",
		heading: "Join workspace",
	},
	"/_authenticated/pair": { url: `/pair?request=${PAIRING_REQUEST}`, heading: "Connect an editor" },
	"/_authenticated/verify-passkey": {
		url: "/verify-passkey",
		heading: "Confirm with your passkey",
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

/** The other sections of the settings, which are one route. Its first section is `/settings` itself. */
export const SETTINGS_SECTION_ROUTES = {
	general: { url: "/settings/general", heading: "Settings", level: 2 },
	notifications: {
		url: "/settings/notifications",
		heading: "Settings",
		level: 2,
		mustReach: ["Connection alerts"],
	},
	ai: {
		url: "/settings/ai",
		heading: "Settings",
		level: 2,
		mustReach: ["Comments on your work"],
	},
	privacy: { url: "/settings/privacy", heading: "Settings", level: 2 },
} satisfies Record<string, SweptRoute>;

export const INSTANCE_ROUTES = {
	"/_authenticated/admin/": { url: "/admin", heading: "Overview" },
	"/_authenticated/admin/audit": { url: "/admin/audit", heading: "Settings" },
	"/_authenticated/admin/ai-budget": { url: "/admin/ai-budget", heading: "Settings" },
	"/_authenticated/admin/integration-apps": {
		url: "/admin/integration-apps",
		heading: "Settings",
	},
	"/_authenticated/admin/login-providers": {
		url: "/admin/login-providers",
		heading: "Settings",
		mustReach: ["GitHub", "University login"],
	},
	"/_authenticated/admin/models": {
		url: "/admin/models",
		heading: "AI models",
		mustReach: ["Spare provider"],
	},
	"/_authenticated/admin/personal-ai": { url: "/admin/personal-ai", heading: "Settings" },
	"/_authenticated/admin/person-data": { url: "/admin/person-data", heading: "People" },
	"/_authenticated/admin/provider-resource-cleanup": {
		url: "/admin/provider-resource-cleanup",
		heading: "Settings",
	},
	"/_authenticated/admin/settings": {
		url: "/admin/settings",
		heading: "Settings",
		mustReach: ["Reviews", "Mentoring", "Publish statistics", "Personal admin protection"],
	},
	"/_authenticated/admin/usage": { url: "/admin/usage", heading: "AI models" },
	"/_authenticated/admin/users": { url: "/admin/users", heading: "People" },
	"/_authenticated/admin/workspaces": { url: "/admin/workspaces", heading: "Workspaces" },
} satisfies Partial<Record<RouteId, SweptRoute>>;

const WORKSPACE_SETTING_SWITCHES = [
	"Shared conversations",
	"Private conversations",
	"Require admin passkeys",
];

export const WORKSPACE_ADMIN_ROUTES = {
	"/_authenticated/w/$workspaceSlug/admin/": {
		url: "/w/acme/admin",
		heading: "Settings",
		mustReach: WORKSPACE_SETTING_SWITCHES,
	},
	"/_authenticated/w/$workspaceSlug/admin/settings": {
		url: "/w/acme/admin/settings",
		heading: "Settings",
		mustReach: WORKSPACE_SETTING_SWITCHES,
	},
	"/_authenticated/w/$workspaceSlug/admin/audit": {
		url: "/w/acme/admin/audit",
		heading: "Settings",
	},
	"/_authenticated/w/$workspaceSlug/admin/integrations/": {
		url: "/w/acme/admin/integrations",
		heading: "Integrations",
	},
	"/_authenticated/w/$workspaceSlug/admin/integrations/failed-events": {
		url: "/w/acme/admin/integrations/failed-events",
		heading: "Failed events",
	},
	"/_authenticated/w/$workspaceSlug/admin/integrations/$page": {
		url: "/w/acme/admin/integrations/slack",
		heading: "Integrations",
	},
	"/_authenticated/w/$workspaceSlug/admin/setup": {
		url: "/w/acme/admin/setup",
		heading: "Acme",
	},
	"/_authenticated/w/$workspaceSlug/admin/members": {
		url: "/w/acme/admin/members",
		heading: "People",
	},
	"/_authenticated/w/$workspaceSlug/admin/models": {
		url: "/w/acme/admin/models",
		heading: "AI models",
	},
	"/_authenticated/w/$workspaceSlug/admin/onboarding": {
		url: "/w/acme/admin/onboarding",
		heading: "Settings",
	},
	"/_authenticated/w/$workspaceSlug/admin/plans/programs/": {
		url: "/w/acme/admin/plans/programs",
		heading: "Mentoring",
	},
	"/_authenticated/w/$workspaceSlug/admin/plans/programs/$programId": {
		url: `/w/acme/admin/plans/programs/${PROGRAM_ID}`,
		heading: "Final project",
		parts: 3,
	},
	"/_authenticated/w/$workspaceSlug/admin/usage": {
		url: "/w/acme/admin/usage",
		heading: "AI models",
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

/**
 * The level of each connection, which opens over Integrations. One route has them all, so their
 * keys name the level, not a route.
 */
export const CONNECTION_LEVEL_ROUTES = {
	code: { url: "/w/acme/admin/integrations?detail=connection%3A1", heading: "Integrations" },
	messages: { url: "/w/acme/admin/integrations?detail=connection%3A2", heading: "Integrations" },
	documents: { url: "/w/acme/admin/integrations?detail=connection%3A3", heading: "Integrations" },
	projects: {
		url: `/w/${GITLAB_WORKSPACE}/admin/integrations?detail=connection%3A1`,
		heading: "Integrations",
		mustReach: ["Include new projects"],
	},
} satisfies Record<string, SweptRoute>;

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
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/": {
		url: "/w/acme/admin/practices/reviews",
		heading: "Reviews",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/overview": {
		url: "/w/acme/admin/practices/reviews/overview",
		heading: "Overview",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/feedback": {
		url: "/w/acme/admin/practices/reviews/feedback",
		heading: "Reviews",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/problems": {
		url: "/w/acme/admin/practices/reviews/problems",
		heading: "Reviews",
	},
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/checks": {
		url: "/w/acme/admin/practices/reviews/checks",
		heading: "Reviews",
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

export const MEMBER_ROUTES = {
	"/_authenticated/w/$workspaceSlug/": { url: "/w/acme", heading: "Mentoring" },
	"/_authenticated/w/$workspaceSlug/people_/$personId": {
		url: `/w/acme/people/${DIRECTORY_PERSON.key}`,
		heading: "Ada Lovelace",
	},
	"/_authenticated/w/$workspaceSlug/reviews/$reviewId": {
		url: `/w/acme/reviews/${openProfileReviewDetail.review.id}`,
		heading: "Review",
	},
	"/_authenticated/w/$workspaceSlug/plans/programs": {
		url: "/w/acme/plans/programs",
		heading: "Mentoring",
	},
	"/_authenticated/w/$workspaceSlug/conversation": {
		url: "/w/acme/conversation",
		heading: "Mentoring",
		mustReach: [/^Helpful \(/u, /^Not helpful \(/u],
	},
	"/_authenticated/w/$workspaceSlug/feedback/": {
		url: "/w/acme/feedback",
		heading: "Mentoring",
	},
	"/_authenticated/w/$workspaceSlug/feedback/$itemId": {
		url: "/w/acme/feedback/101",
		heading: refText(WORK_ITEM_DETAIL.item.reference, "named"),
	},
	"/_authenticated/w/$workspaceSlug/my-reviews": {
		url: "/w/acme/my-reviews",
		heading: "My reviews",
	},
	"/_authenticated/w/$workspaceSlug/onboarding": {
		url: "/w/acme/onboarding",
		heading: "Your AI choice",
	},
	"/_authenticated/w/$workspaceSlug/practices": {
		url: "/w/acme/practices?view=yours",
		heading: "Practices",
	},
	"/_authenticated/w/$workspaceSlug/people": {
		url: "/w/acme/people",
		heading: "People",
	},
	"/_authenticated/w/$workspaceSlug/work_/items/$itemId": {
		url: `/w/acme/work/items/${WORK_ITEM_DETAIL.item.id}`,
		heading: refText(WORK_ITEM_DETAIL.item.reference, "named"),
	},
	"/_authenticated/w/$workspaceSlug/work": {
		url: "/w/acme/work?view=yours",
		heading: "Work",
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

/** The catalog of Learning, for the admins of the instance. */
export const LEARNING_CATALOG_ROUTES = {
	"/_authenticated/admin/learning-catalog/": {
		url: "/admin/learning-catalog",
		heading: "Learning catalog",
	},
	"/_authenticated/admin/learning-catalog/$key": {
		url: "/admin/learning-catalog/one-logical-change",
		heading: "Keep each commit to one logical change",
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

/** Learning, which every member reads, and its pages under Manage. */
export const LEARNING_ROUTES = {
	"/_authenticated/w/$workspaceSlug/learning/": { url: "/w/acme/learning", heading: "Learning" },
	"/_authenticated/w/$workspaceSlug/learning/outcomes/": {
		url: "/w/acme/learning/outcomes",
		heading: "Learning",
	},
	"/_authenticated/w/$workspaceSlug/learning/outcomes/$key": {
		url: "/w/acme/learning/outcomes/choose-the-cases-that-would-find-a-mistake",
		heading: "Choose the few cases that would find a mistake",
	},
	"/_authenticated/w/$workspaceSlug/learning/activities/": {
		url: "/w/acme/learning/activities",
		heading: "Learning",
	},
	"/_authenticated/w/$workspaceSlug/learning/activities/$key": {
		url: "/w/acme/learning/activities/list-five-inputs-before-you-test",
		heading: "List five inputs before you write a test",
	},
	"/_authenticated/w/$workspaceSlug/learning/resources/": {
		url: "/w/acme/learning/resources",
		heading: "Learning",
	},
	"/_authenticated/w/$workspaceSlug/learning/resources/$key": {
		url: "/w/acme/learning/resources/how-to-debug",
		heading: "How to debug",
	},
	"/_authenticated/w/$workspaceSlug/admin/learning/": {
		url: "/w/acme/admin/learning",
		heading: "Learning",
	},
	"/_authenticated/w/$workspaceSlug/admin/learning/outcomes/": {
		url: "/w/acme/admin/learning/outcomes",
		heading: "Learning",
	},
	"/_authenticated/w/$workspaceSlug/admin/learning/outcomes/$key": {
		url: "/w/acme/admin/learning/outcomes/make-parts-that-work-alone",
		heading: "Split a large change into parts that each work alone",
	},
	"/_authenticated/w/$workspaceSlug/admin/learning/activities/": {
		url: "/w/acme/admin/learning/activities",
		heading: "Learning",
	},
	"/_authenticated/w/$workspaceSlug/admin/learning/activities/$key": {
		url: "/w/acme/admin/learning/activities/split-your-next-change",
		heading: "Split your next change",
	},
	"/_authenticated/w/$workspaceSlug/admin/learning/resources/": {
		url: "/w/acme/admin/learning/resources",
		heading: "Learning",
	},
	"/_authenticated/w/$workspaceSlug/admin/learning/resources/$key": {
		url: "/w/acme/admin/learning/resources/keep-each-commit-to-one-logical-change",
		heading: "Keep each commit to one logical change",
	},
	"/_authenticated/w/$workspaceSlug/admin/learning/catalog": {
		url: "/w/acme/admin/learning/catalog",
		heading: "Take from the catalog",
	},
	"/_authenticated/w/$workspaceSlug/admin/learning/releases": {
		url: "/w/acme/admin/learning/releases",
		heading: "New texts of the catalog",
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

/** The workflow runs and the workflows of the workspace, and the reader's own run and Hephaestus activity. */
export const RUNTIME_ROUTES = {
	"/_authenticated/w/$workspaceSlug/admin/runs/": { url: "/w/acme/admin/runs", heading: "Runs" },
	"/_authenticated/w/$workspaceSlug/admin/runs/$reviewId/$run": {
		url: `/w/acme/admin/runs/${RUN_ADDRESS.review}/${RUN_ADDRESS.run}`,
		heading: "Run",
	},
	"/_authenticated/w/$workspaceSlug/admin/workflows/": {
		url: "/w/acme/admin/workflows",
		heading: "Workflows",
	},
	"/_authenticated/w/$workspaceSlug/admin/workflows/$workflow": {
		url: `/w/acme/admin/workflows/${RUN_ADDRESS.workflow}`,
		heading: "Record the outcome of a closed issue",
	},
	"/_authenticated/w/$workspaceSlug/my-reviews_/$review/runs/$run": {
		url: `/w/acme/my-reviews/${RUN_ADDRESS.review}/runs/${RUN_ADDRESS.run}`,
		heading: "Run",
	},
	"/_authenticated/w/$workspaceSlug/activity": {
		url: "/w/acme/activity",
		heading: "Hephaestus activity",
	},
} satisfies Partial<Record<RouteId, SweptRoute>>;

/** Every swept route, for the check that no signed-in page is left out. */
export const SWEPT_ROUTE_IDS: readonly string[] = [
	ACCOUNT_ROUTES,
	INSTANCE_ROUTES,
	WORKSPACE_ADMIN_ROUTES,
	PRACTICE_ADMIN_ROUTES,
	PRACTICE_REVIEW_ROUTES,
	MEMBER_ROUTES,
	LEARNING_ROUTES,
	LEARNING_CATALOG_ROUTES,
	RUNTIME_ROUTES,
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
	SETTINGS_SECTION_ROUTES,
	INSTANCE_ROUTES,
	WORKSPACE_ADMIN_ROUTES,
	PRACTICE_ADMIN_ROUTES,
	PRACTICE_REVIEW_ROUTES,
	MEMBER_ROUTES,
	LEARNING_ROUTES,
	LEARNING_CATALOG_ROUTES,
	RUNTIME_ROUTES,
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
			const { href, pathname } = router.buildLocation(
				// The settings open over any page. Their own address shows them alone.
				command.link.mask ?? command.link,
			);
			const swept = ALL_SWEPT_ROUTES.find(
				({ url }) => new URL(url, "http://localhost").pathname === pathname,
			);
			if (swept === undefined) {
				throw new Error(`${href}: the command "${id}" opens a page that no sweep group renders.`);
			}
			pages.set(href, {
				name: `${command.label} (${id})`,
				url: href,
				heading: swept.heading,
				level: swept.level,
			});
		}
	}
	return [...pages.values()];
}
