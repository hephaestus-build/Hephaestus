import { createMemoryHistory, createRouter } from "@tanstack/react-router";
import { type HttpHandler, HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { isRecord } from "@/lib/is-record";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { hasText } from "@/lib/text";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { routeTree } from "@/routeTree.gen";
import { loadRouteCode, ROUTE_RENDER_WAIT, testQueryClient } from "@/test/router-harness";

beforeAll(
	async () =>
		loadRouteCode(
			...adminUrls,
			"/",
			"/admin",
			"/admin/users",
			"/admin/usage",
			"/w/hephaestus/admin/usage",
			"/w/hephaestus/admin/practices",
			"/w/hephaestus/admin/practices/releases",
			"/w/hephaestus/admin/integrations",
			"/w/hephaestus/admin/setup",
			"/w/hephaestus/onboarding",
		),
	ROUTE_RENDER_WAIT.timeout,
);

// The page is not workspace-scoped, so the reader belongs to no workspace here.
beforeEach(() => {
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

function newRouter(url?: string) {
	return createRouter({
		...ROUTER_SEARCH,
		routeTree,
		...(hasText(url) ? { history: createMemoryHistory({ initialEntries: [url] }) } : {}),
		// A fresh client per case: a shared cache would let one role's answer satisfy another's guard.
		context: { queryClient: testQueryClient(), auth: undefined },
	});
}

// `routesById` is keyed by generated route id, and its value type does not survive `Object.values`,
// so `Object.values` widens to `any` and `fullPath` is narrowed on the way out rather than asserted.
const adminUrls = Object.values(newRouter().routesById)
	.map((route) => (isRecord(route) ? route.fullPath : undefined))
	.filter((fullPath): fullPath is string => typeof fullPath === "string")
	.filter((fullPath) => fullPath.startsWith("/admin/"));

function appRoleHandler(appRole: "APP_ADMIN" | "APP_USER") {
	return http.get("*/user", () => HttpResponse.json({ ...currentUser, appRole, roles: [] }));
}

function mockAppRole(appRole: "APP_ADMIN" | "APP_USER") {
	server.use(appRoleHandler(appRole));
}

async function land(url: string) {
	const router = newRouter(url);
	await router.load();
	return router.state.location.pathname;
}

/** Catches the bypass a route file cannot show: an /admin URL that does not nest under the gate. */
describe("instance-admin route gate", () => {
	it("enumerates the instance-admin routes rather than trusting a hand-written list", () => {
		// A filter that matched nothing would leave every case below vacuously green.
		expect(adminUrls.length).toBeGreaterThanOrEqual(6);
		expect(adminUrls).toContain("/admin/users");
		expect(adminUrls).toContain("/admin/usage");
	});

	it.each(adminUrls)("redirects a non-admin away from %s", async (url) => {
		mockAppRole("APP_USER");
		await expect(land(url)).resolves.toBe("/");
	});

	it("keeps an instance admin out of organization administration", async () => {
		mockAppRole("APP_ADMIN");
		await expect(land("/admin/users")).resolves.toBe("/");
		await expect(land("/admin/models")).resolves.toBe("/admin/models");
		await expect(land("/admin/audit")).resolves.toBe("/admin/audit");
		await expect(land("/admin/integration-apps")).resolves.toBe("/");
		await expect(land("/admin/personal-ai")).resolves.toBe("/");
		await expect(land("/admin/ai-budget")).resolves.toBe("/");
	});
	it("admits the organization admin only to organization pages", async () => {
		server.use(
			http.get("*/user", () =>
				HttpResponse.json({ ...currentUser, appRole: "USER", roles: ["organization_admin"] }),
			),
		);
		await expect(land("/admin/login-providers")).resolves.toBe("/admin/login-providers");
		await expect(land("/admin/integration-apps")).resolves.toBe("/admin/integration-apps");
		await expect(land("/admin/personal-ai")).resolves.toBe("/admin/personal-ai");
		await expect(land("/admin/ai-budget")).resolves.toBe("/admin/ai-budget");
		await expect(land("/admin/settings")).resolves.toBe("/");
		await expect(land("/admin/users")).resolves.toBe("/admin/users");
		await expect(land("/admin/audit")).resolves.toBe("/admin/audit");
	});
});

/** A workspace admin who is a member; `handlers` replace what a case changes. */
async function titleOf(url: string, ...handlers: HttpHandler[]) {
	mockAppRole("APP_ADMIN");
	server.use(
		// MSW answers with the first match, so a case's handlers go before the defaults.
		...handlers,
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("hephaestus")])),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
	);
	const router = newRouter(url);
	await router.load();
	const titlesOutsideIn = router.state.matches
		.flatMap((match) => match.meta ?? [])
		.map((tag) => tag?.title)
		.filter((title): title is string => typeof title === "string");
	return titlesOutsideIn.at(-1);
}

/** Both consoles reuse page names, so the title is all that separates two open admin tabs. */
describe("admin tab titles", () => {
	it.each([
		["/admin/usage", "AI models: Usage and budget · Instance administration · Hephaestus"],
		["/w/hephaestus/admin/usage", "AI models: Usage and budget · Admin · Hephaestus"],
	])("distinguishes %s in the tab title", async (url, title) => {
		await expect(titleOf(url)).resolves.toBe(title);
	});
});

/** A tab title repeats the name of the link that opened the page (WCAG 2.2 SC 2.4.2). */
describe("tab titles name the page the link opened", () => {
	it.each([
		["/admin", "Overview · Instance administration · Hephaestus"],
		["/w/hephaestus/admin/practices", "Practice setup · Admin · Hephaestus"],
		["/w/hephaestus/admin/practices/releases", "Catalog updates · Admin · Hephaestus"],
		["/w/hephaestus/admin/integrations", "Integrations · Admin · Hephaestus"],
		["/w/hephaestus/admin/setup", "Set up workspace · Admin · Hephaestus"],
		["/w/hephaestus/onboarding", "Your AI choice · Hephaestus"],
	])("titles %s", async (url, title) => {
		await expect(titleOf(url)).resolves.toBe(title);
	});
});
