import { noop } from "@tanstack/react-query";
import { createMemoryHistory, createRouter } from "@tanstack/react-router";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it, vi } from "vitest";

import { listWorkspacesQueryKey } from "@/api/@tanstack/react-query.gen";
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
			"/w/acme/work",
			"/w/acme/conversation",
			"/w/acme/feedback",
			"/w/acme/practices",
			"/w/acme/onboarding",
			"/w/acme/people",
			"/workspaces/new",
			"/login",
			"/example",
		),
	ROUTE_RENDER_WAIT.timeout,
);

const DEEP_LINK = "/w/foreign/conversation?thread=65ee0cb0-99dd-4b0f-86cb-bc8bfb5bbbed";
// A workspace opens on the conversation of Mentoring.
const WORKSPACE_HOME = "/w/acme/conversation";
// Where it opens when the member's setup or the workspace list cannot be read.
const WORK = "/w/acme/work";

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
		const destination = "/w/acme/people?view=mine#feedback";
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
		expect(location.pathname).toBe(WORK);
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

	it("opens Mentoring on the conversation, carrying the search", async () => {
		listWorkspaces("acme");
		const location = await land("/w/acme?chromeWorkspace=acme");
		expect(location.pathname).toBe(WORKSPACE_HOME);
		expect(location.search).toMatchObject({ chromeWorkspace: "acme" });
	});

	const erased = { conversationRefusal: "PERSON_ERASED" } as const;
	const noAi = { aiChoice: "NO_AI", conversationRefusal: "NO_AI" } as const;
	// The server names one reason only, and the stop comes before the choice.
	const noAiWhilePaused = { aiChoice: "NO_AI", conversationRefusal: "PAUSED" } as const;
	it.each([
		["erased", true, erased, "/w/acme/feedback"],
		["erased", false, erased, WORK],
		["No AI", true, noAi, "/w/acme/feedback"],
		["No AI", false, noAi, WORK],
		["No AI while Hephaestus is paused", true, noAiWhilePaused, "/w/acme/feedback"],
	] as const)(
		"opens elsewhere for a person who cannot have a conversation or chose No AI (%s, practices reviewed: %s)",
		async (_name, practicesEnabled, setup, home) => {
			server.use(
				http.get("*/workspaces", () =>
					HttpResponse.json([workspaceListItem("acme", { practicesEnabled })]),
				),
				http.get("*/workspaces/acme/onboarding/me", () =>
					HttpResponse.json({ ...workspaceOnboarding(), ...setup }),
				),
			);
			const location = await land("/w/acme?chromeWorkspace=acme");
			expect(location.pathname).toBe(home);
			expect(location.search).toMatchObject({ chromeWorkspace: "acme" });
		},
	);

	it("leads the earlier address of the example to the public example, on the same step", async () => {
		listWorkspaces("acme");
		const location = await land("/w/acme/example?view=evidence&returnTo=%2Fw%2Facme%2Fwork");
		expect(location.pathname).toBe("/example");
		expect(location.search).toStrictEqual({ view: "evidence" });
	});

	it("opens Activity when the workspace list cannot be fetched", async () => {
		server.use(http.get("*/workspaces", () => HttpResponse.error()));
		const location = await land("/w/acme");
		expect(location.pathname).toBe(WORK);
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
		expect(location.href).toBe("/w/brand-new/conversation");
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
		const landing = land(WORK);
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
		expect(location.pathname).toBe(WORK);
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
