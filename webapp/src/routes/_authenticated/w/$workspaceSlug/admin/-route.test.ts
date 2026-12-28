import { createMemoryHistory, createRouter } from "@tanstack/react-router";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { listWorkspacesQueryKey } from "@/api/@tanstack/react-query.gen";
import { isRecord } from "@/lib/is-record";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { hasText } from "@/lib/text";
import type { WorkspaceRole } from "@/lib/workspace-roles";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { routeTree } from "@/routeTree.gen";
import { loadRouteCode, ROUTE_RENDER_WAIT, testQueryClient } from "@/test/router-harness";

// The workspace reviews practices, so its home is the Practice profile.
const WORKSPACE_HOME = "/w/acme/practices";

const movedAdminUrls = [
	"/w/acme/integrations",
	"/w/acme/integrations/github",
	"/w/acme/integrations/gitlab",
	"/w/acme/integrations/slack",
	"/w/acme/integrations/outline",
	"/w/acme/integrations/failed-events",
	"/w/acme/models",
	"/w/acme/models/usage",
	"/w/acme/settings",
	"/w/acme/settings/security",
	"/w/acme/settings/audit",
];

beforeAll(
	async () =>
		loadRouteCode(
			...adminUrls,
			...movedAdminUrls,
			"/w/acme/practices",
			"/w/acme/admin/settings",
			"/w/acme/admin/onboarding",
			"/w/acme/admin/members",
			"/w/acme/conversation",
		),
	ROUTE_RENDER_WAIT.timeout,
);

function newRouter(url?: string, queryClient = testQueryClient()) {
	return createRouter({
		...ROUTER_SEARCH,
		routeTree,
		...(hasText(url) ? { history: createMemoryHistory({ initialEntries: [url] }) } : {}),
		context: {
			// A fresh client per case: a shared cache would let one role's answer satisfy another's guard.
			queryClient,
			auth: undefined,
		},
	});
}

// `routesById` is keyed by generated route id, and its value type does not survive `Object.values`,
// so `Object.values` widens to `any` and `fullPath` is narrowed on the way out rather than asserted.
const routePaths = Object.values(newRouter().routesById)
	.map((route) => (isRecord(route) ? route.fullPath : undefined))
	.filter((fullPath): fullPath is string => typeof fullPath === "string");
const adminUrls = routePaths
	.filter(
		(fullPath) =>
			fullPath.startsWith("/w/$workspaceSlug/admin/") || fullPath === "/w/$workspaceSlug/overview",
	)
	.map((fullPath) => fullPath.replace("$workspaceSlug", "acme"));

function mockMembership(role: WorkspaceRole | null) {
	server.use(
		http.get("*/workspaces/:workspaceSlug/members/me", () => {
			if (role) {
				return HttpResponse.json(ownMembership(role));
			}
			// The server answers a non-member with 400, not 403.
			return HttpResponse.json({ status: 400, title: "Bad Request" }, { status: 400 });
		}),
	);
}

async function land(url: string) {
	const router = newRouter(url);
	await router.load();
	return router.state.location.pathname;
}

/** Guards the bypass a route file cannot show: an /admin URL that does not nest under the gate. */
describe("workspace-admin route gate", () => {
	beforeEach(() => {
		server.use(
			http.get("*/user", () => HttpResponse.json({ ...currentUser, appRole: "APP_USER" })),
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
			),
		);
	});

	it("enumerates the admin routes rather than trusting a hand-written list", () => {
		// A filter that matched nothing would leave every case below vacuously green.
		expect(adminUrls.length).toBeGreaterThanOrEqual(19);
		expect(adminUrls).toContain("/w/acme/admin/settings");
	});

	it.each([
		"/w/$workspaceSlug/achievements",
		"/w/$workspaceSlug/user/$username/achievements",
		"/w/$workspaceSlug/admin/achievements",
		"/w/$workspaceSlug/admin/achievement-designer",
		"/w/$workspaceSlug/reviews",
		"/w/$workspaceSlug/reviews/",
		"/w/$workspaceSlug/reviews/$artifactKind/$artifactId",
	])("does not register the retired route %s", (path) => {
		expect(routePaths).not.toContain(path);
	});

	it("keeps an administrator on the admin page when the membership read cannot be answered", async () => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json({ status: 503 }, { status: 503 }),
			),
		);
		const router = newRouter("/w/acme/settings");
		await router.load();
		expect(router.state.location.pathname).toBe("/w/acme/settings");
		expect(router.state.matches.some((match) => match.status === "error")).toBe(true);
	});

	it.each([...adminUrls, ...movedAdminUrls])("redirects a MEMBER away from %s", async (url) => {
		mockMembership("MEMBER");
		await expect(land(url)).resolves.toBe(WORKSPACE_HOME);
	});

	it("admits an instance administrator to a verified nonmember workspace's admin page", async () => {
		server.use(
			http.get("*/user", () => HttpResponse.json(currentUser)),
			http.get("*/workspaces/tutors", () =>
				HttpResponse.json({ workspaceSlug: "tutors", displayName: "Tutors" }),
			),
		);
		mockMembership(null);
		await expect(land("/w/tutors/admin/settings")).resolves.toBe("/w/tutors/settings");
	});

	it("opens a nonmember workspace's administration address on its overview", async () => {
		server.use(
			http.get("*/user", () => HttpResponse.json(currentUser)),
			http.get("*/workspaces/tutors", () =>
				HttpResponse.json({ workspaceSlug: "tutors", displayName: "Tutors" }),
			),
		);
		mockMembership(null);
		await expect(land("/w/tutors/admin")).resolves.toBe("/w/tutors/overview");
	});

	it("freshly verifies the same nonmember administration target on navigation during a member-list outage", async () => {
		let targetReads = 0;
		server.use(
			http.get("*/user", () => HttpResponse.json(currentUser)),
			http.get("*/workspaces/tutors", () => {
				targetReads += 1;
				return HttpResponse.json({ workspaceSlug: "tutors", displayName: "Tutors" });
			}),
		);
		mockMembership(null);
		const queryClient = testQueryClient();
		const router = newRouter("/w/tutors/admin/settings", queryClient);
		await router.load();
		expect(router.state.location.pathname).toBe("/w/tutors/settings");
		const initialReads = targetReads;
		server.use(http.get("*/workspaces", () => HttpResponse.json({ status: 503 }, { status: 503 })));
		await queryClient.invalidateQueries({
			queryKey: listWorkspacesQueryKey(),
			refetchType: "none",
		});
		await router.navigate({
			to: "/w/$workspaceSlug/admin/members",
			params: { workspaceSlug: "tutors" },
		});
		expect(router.state.location.pathname).toBe("/w/tutors/admin/members");
		expect(targetReads).toBeGreaterThan(initialReads);
		const match = router.state.matches.find(
			(candidate) => candidate.routeId === "/_authenticated/w/$workspaceSlug",
		);
		expect(match?.context).toMatchObject({
			administrationWorkspace: { workspaceSlug: "tutors" },
			workspace: undefined,
		});
	});

	it("refuses navigation when fresh target verification fails during a member-list outage", async () => {
		server.use(
			http.get("*/user", () => HttpResponse.json(currentUser)),
			http.get("*/workspaces/tutors", () =>
				HttpResponse.json({ workspaceSlug: "tutors", displayName: "Tutors" }),
			),
		);
		mockMembership(null);
		const queryClient = testQueryClient();
		const router = newRouter("/w/tutors/admin/settings", queryClient);
		await router.load();
		server.use(
			http.get("*/workspaces", () => HttpResponse.json({ status: 503 }, { status: 503 })),
			http.get("*/workspaces/tutors", () => HttpResponse.json({ status: 403 }, { status: 403 })),
		);
		await queryClient.invalidateQueries({
			queryKey: listWorkspacesQueryKey(),
			refetchType: "none",
		});
		await router.navigate({
			to: "/w/$workspaceSlug/admin/members",
			params: { workspaceSlug: "tutors" },
		});
		expect(
			router.state.matches.find(
				(candidate) => candidate.routeId === "/_authenticated/w/$workspaceSlug",
			)?.status,
		).toBe("error");
	});

	it.each([403, 404, 503])(
		"surfaces target verification failure %s without entering administration",
		async (status) => {
			server.use(
				http.get("*/user", () => HttpResponse.json(currentUser)),
				http.get("*/workspaces/tutors", () => HttpResponse.json({ status }, { status })),
			);
			mockMembership(null);
			const router = newRouter("/w/tutors/admin/settings");
			await router.load();
			expect(
				router.state.matches.find((match) => match.routeId === "/_authenticated/w/$workspaceSlug")
					?.status,
			).toBe("error");
		},
	);

	it("keeps an ordinary nonmember out of an unlisted workspace's administration", async () => {
		let targetReads = 0;
		server.use(
			http.get("*/workspaces/tutors", () => {
				targetReads += 1;
				return HttpResponse.json({ workspaceSlug: "tutors" });
			}),
		);
		mockMembership(null);
		await expect(land("/w/tutors/admin/settings")).resolves.toBe(WORKSPACE_HOME);
		expect(targetReads).toBe(0);
	});

	it("does not extend instance administration to ordinary nonmember workspace pages", async () => {
		server.use(http.get("*/user", () => HttpResponse.json(currentUser)));
		await expect(land("/w/tutors/conversation")).resolves.toBe(WORKSPACE_HOME);
	});

	it.each(["/w/acme/admin", "/w/acme/admin/", "/w/acme/admin/settings"])(
		"opens %s on the settings",
		async (url) => {
			mockMembership("ADMIN");
			await expect(land(url)).resolves.toBe("/w/acme/settings");
		},
	);

	it("keeps the query and fragment of an old integration email", async () => {
		mockMembership("ADMIN");
		const router = newRouter("/w/acme/admin/integrations/scm?repository=org%2Frepo#sync");
		await router.load();
		expect(router.state.location.pathname).toBe("/w/acme/integrations/github");
		expect(router.state.location.search).toMatchObject({ repository: "org/repo" });
		expect(router.state.location.hash).toBe("sync");
	});

	it.each(["/w/acme/admin", "/w/acme/admin/"])("opens %s on the overview", async (url) => {
		mockMembership("ADMIN");
		await expect(land(url)).resolves.toBe("/w/acme/overview");
	});

	it.each(["ADMIN", "OWNER"] as const)("opens first visit settings for an %s", async (role) => {
		mockMembership(role);
		const router = newRouter("/w/acme/admin/onboarding");
		await router.load();
		expect(router.state.location.pathname).toBe("/w/acme/settings");
		expect(router.state.location.hash).toBe("first-visit");
	});

	it("redirects a non-member", async () => {
		mockMembership(null);
		await expect(land("/w/acme/admin/settings")).resolves.toBe(WORKSPACE_HOME);
	});

	it("redirects when the membership cannot be resolved", async () => {
		server.use(http.get("*/workspaces/:workspaceSlug/members/me", () => HttpResponse.error()));
		await expect(land("/w/acme/admin/settings")).resolves.toBe(WORKSPACE_HOME);
	});
});
