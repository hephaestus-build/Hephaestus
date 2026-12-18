import { noop } from "@tanstack/react-query";
import { createMemoryHistory, createRouter } from "@tanstack/react-router";
import { render } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { createElement } from "react";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import { listWorkspacesQueryKey } from "@/api/@tanstack/react-query.gen";
import { ToastHost } from "@/components/ui/ToastHost";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { routeTree } from "@/routeTree.gen";
import { apiPathOf } from "@/test/api-path";
import { deferred } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, testQueryClient } from "@/test/router-harness";

beforeAll(
	async () =>
		loadRouteCode(
			"/w/acme",
			"/w/acme/activity",
			"/w/acme/conversation",
			"/w/acme/practice-profile",
			"/w/acme/onboarding",
			"/w/acme/teams",
			"/workspaces/new",
			"/login",
		),
	ROUTE_RENDER_WAIT.timeout,
);

// The gate tells a reader in a toast that a link named a workspace they cannot open. The app's root
// renders the toast host, which `router.load()` does not, so each test renders it. Without a host, the
// toaster's development check throws a second after the first toast, which can be after the file ends.
beforeEach(() => {
	render(createElement(ToastHost));
});

const DEEP_LINK = "/w/foreign/conversation?thread=65ee0cb0-99dd-4b0f-86cb-bc8bfb5bbbed";
// The fixture workspace does not review practices, so its home is Activity.
const WORKSPACE_HOME = "/w/acme/activity";

function listWorkspaces(...slugs: string[]) {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json(slugs.map((slug) => workspaceListItem(slug)))),
	);
}

async function land(url: string, queryClient = testQueryClient()) {
	const router = createRouter({
		...ROUTER_SEARCH,
		routeTree,
		history: createMemoryHistory({ initialEntries: [url] }),
		context: { queryClient, auth: undefined },
	});
	await router.load();
	return router.state.location;
}

/** The gate every `/w/<slug>/…` route inherits, driven through the generated tree. */
describe("workspace route gate", () => {
	it("welcomes an existing member on their first workspace visit", async () => {
		listWorkspaces("acme");
		server.use(
			http.get("*/workspaces/acme/onboarding/me", () =>
				HttpResponse.json({
					...workspaceOnboarding(),
					enabled: true,
					needsSetup: true,
				}),
			),
		);
		const location = await land("/w/acme");
		expect(location.pathname).toBe("/w/acme/onboarding");
	});
	it("preserves the original destination including search and fragment", async () => {
		listWorkspaces("acme");
		server.use(
			http.get("*/workspaces/acme/onboarding/me", () =>
				HttpResponse.json({ ...workspaceOnboarding(), enabled: true, needsSetup: true }),
			),
		);
		const destination = "/w/acme/teams?view=mine#feedback";
		const location = await land(destination);
		expect(location.pathname).toBe("/w/acme/onboarding");
		expect(location.search).toMatchObject({ returnTo: destination });
	});
	it("does not redirect the onboarding page into itself", async () => {
		listWorkspaces("acme");
		server.use(
			http.get("*/workspaces/acme/onboarding/me", () =>
				HttpResponse.json({ ...workspaceOnboarding(), enabled: true, needsSetup: true }),
			),
		);
		const location = await land("/w/acme/onboarding");
		expect(location.pathname).toBe("/w/acme/onboarding");
	});
	it("does not revoke membership when onboarding cannot load", async () => {
		listWorkspaces("acme");
		server.use(
			http.get("*/workspaces/acme/onboarding/me", () => new HttpResponse(null, { status: 503 })),
		);
		const location = await land("/w/acme", testQueryClient());
		expect(location.pathname).toBe(WORKSPACE_HOME);
	});
	it("returns an inaccessible workspace's deep link to an accessible workspace home", async () => {
		listWorkspaces("acme");
		const location = await land(DEEP_LINK);
		expect(location.href).toBe(WORKSPACE_HOME);
	});

	it("returns to the home page when no workspace is accessible", async () => {
		listWorkspaces();
		const location = await land(DEEP_LINK);
		expect(location.href).toBe("/");
	});

	it("keeps the route when the workspace list cannot be fetched", async () => {
		server.use(http.get("*/workspaces", () => HttpResponse.error()));
		const location = await land(DEEP_LINK);
		expect(location.href).toBe(DEEP_LINK);
	});

	it("opens the Practice profile where the workspace reviews practices, carrying the search", async () => {
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
			),
		);
		const location = await land("/w/acme?chromeWorkspace=acme");
		expect(location.pathname).toBe("/w/acme/practice-profile");
		expect(location.search).toMatchObject({ chromeWorkspace: "acme" });
	});

	it("opens a reachable workspace on Activity where it does not review practices, carrying the search", async () => {
		listWorkspaces("acme");
		const location = await land("/w/acme?chromeWorkspace=acme");
		expect(location.pathname).toBe(WORKSPACE_HOME);
		expect(location.search).toMatchObject({ chromeWorkspace: "acme" });
	});

	it("opens Activity when the workspace list cannot be fetched", async () => {
		server.use(http.get("*/workspaces", () => HttpResponse.error()));
		const location = await land("/w/acme");
		expect(location.pathname).toBe(WORKSPACE_HOME);
	});

	it("opens a just-created workspace the cache carries before the server lists it", async () => {
		listWorkspaces("acme");
		// The app's own `staleTime` (`integrations/tanstack-query/root-provider.tsx`), so the gate
		// answers from the list the creation wizard wrote rather than refetching past it.
		const queryClient = testQueryClient({ staleTime: 30_000 });
		queryClient.setQueryData(listWorkspacesQueryKey(), [
			workspaceListItem("acme"),
			workspaceListItem("brand-new"),
		]);

		const location = await land("/w/brand-new", queryClient);
		expect(location.href).toBe("/w/brand-new/activity");
	});

	it("reads no notice, and starts membership beside the onboarding gate", async () => {
		listWorkspaces("acme");
		const onboarding = deferred();
		server.use(
			http.get("*/workspaces/acme/onboarding/me", async () => {
				await onboarding.promise;
				return HttpResponse.json(workspaceOnboarding());
			}),
			http.get("*/workspaces/acme/members/me", () => new HttpResponse(null, { status: 404 })),
		);
		const started: string[] = [];
		const record = ({ request }: { request: Request }) => {
			started.push(apiPathOf(request.url));
		};
		server.events.on("request:start", record);
		const landing = land(WORKSPACE_HOME);
		try {
			// The onboarding gate has not answered, so membership started beside it, not after the page.
			await vi.waitFor(
				() =>
					expect(started).toStrictEqual(
						expect.arrayContaining([
							"/workspaces/acme/members/me",
							"/workspaces/acme/onboarding/me",
						]),
					),
				{ timeout: 10_000 },
			);
		} finally {
			onboarding.resolve();
			await landing.catch(noop);
			server.events.removeListener("request:start", record);
		}
		const location = await landing;
		expect(location.pathname).toBe(WORKSPACE_HOME);
		// The identity carries the consent answer.
		expect(started).not.toContain("/user/consent");
	});

	it("reads nothing of a workspace that the reader's list does not name", async () => {
		listWorkspaces("acme");
		const scoped: string[] = [];
		server.use(
			http.get("*/workspaces/foreign/*", ({ request }) => {
				scoped.push(apiPathOf(request.url));
				return new HttpResponse(null, { status: 401 });
			}),
			http.get("*/workspaces/foreign/*/*", ({ request }) => {
				scoped.push(apiPathOf(request.url));
				return new HttpResponse(null, { status: 401 });
			}),
		);
		const location = await land(DEEP_LINK);
		expect(location.href).toBe(WORKSPACE_HOME);
		expect(scoped).toStrictEqual([]);
	});
});
