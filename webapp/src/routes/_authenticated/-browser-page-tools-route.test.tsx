import { act, cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";

import {
	getAccountAiChoiceQueryKey,
	getUserFeaturesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { AiChoice } from "@/api/types.gen";
import { isRecord } from "@/lib/is-record";
import { pageBridge } from "@/lib/page-tools/bridge";
import { setBrowserAssistantGrant } from "@/lib/page-tools/browser-grant";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { mockFeatureFlags } from "@/runtime/feature-flags/testing";
import { nextFrame } from "@/test/async";
import { ConversationFake } from "@/test/conversation-server";
import {
	callTool,
	installModelContext,
	liveTools,
	type RegisteredTool,
} from "@/test/model-context";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

/** `currentUser` in the mock fixtures has the id 42. */
const ACCOUNT = "42";
const GRANT_KEY = `hephaestus:browser-assistant:${ACCOUNT}`;
const PAGE_TOOLS = new Set(["act", "open_page", "query", "snapshot"]);

beforeAll(async () => {
	// A switch of the workspace lands on its Activity page, so its code loads here too.
	await loadRouteCode(
		"/settings",
		"/w/acme/conversation",
		"/w/acme/people",
		"/w/acme/work?view=yours",
	);
	await import("@/lib/page-tools/browser-tools");
	await pageBridge();
}, ROUTE_RENDER_WAIT.timeout);

let registered: RegisteredTool[] = [];
const answered = { features: false, aiChoice: false };

function serve({ pageTools = true, choice = "CLOUD" }: { pageTools?: boolean; choice?: AiChoice }) {
	server.use(
		http.get("*/user/features", () => {
			answered.features = true;
			return HttpResponse.json(mockFeatureFlags({ PAGE_TOOLS: pageTools }));
		}),
		http.get("*/user/ai-choice", () => {
			answered.aiChoice = true;
			return HttpResponse.json({ choice, updatedAt: "2026-11-01T10:00:00Z" });
		}),
	);
}

beforeEach(() => {
	answered.features = false;
	answered.aiChoice = false;
	registered = installModelContext();
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([
				workspaceListItem("acme", { displayName: "Acme" }),
				workspaceListItem("beta", { id: 2, displayName: "Beta" }),
			]),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", ({ params }) =>
			HttpResponse.json(ownMembership(params.workspaceSlug === "acme" ? "ADMIN" : "MEMBER")),
		),
		http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/people", () =>
			HttpResponse.json({ content: [], totalPages: 0 }),
		),
		http.get("*/workspaces/:workspaceSlug/members", () =>
			HttpResponse.json({ content: [], totalPages: 0 }),
		),
		http.get("*/workspaces/:workspaceSlug/team-projects/mine", () => HttpResponse.json([])),
		// Teams reads the workspace to know whether to list the reader's team projects.
		http.get("*/workspaces/:workspaceSlug", ({ params }) =>
			HttpResponse.json(workspaceListItem(String(params.workspaceSlug))),
		),
		// A switch of the workspace lands on its Activity page, which this test does not read.
		http.get("*/workspaces/:workspaceSlug/activity/*", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		// No conversation yet: the header's conversation entry reads it on a workspace page.
		http.get("*/workspaces/:workspaceSlug/conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
	);
});

afterEach(() => {
	delete document.modelContext;
	window.localStorage.clear();
});

function liveNames(): Set<string> {
	return new Set(liveTools(registered).map((tool) => tool.name));
}

function liveOpenPage(): RegisteredTool {
	const tool = liveTools(registered).find((each) => each.name === "open_page");
	if (tool === undefined) {
		throw new Error("open_page is not registered");
	}
	return tool;
}

function openPageIds(tool: RegisteredTool): unknown {
	const schema: unknown = tool.inputSchema;
	return isRecord(schema) && isRecord(schema.properties) && isRecord(schema.properties.page)
		? schema.properties.page.enum
		: undefined;
}

async function registeredTools() {
	await waitFor(() => expect(liveNames()).toStrictEqual(PAGE_TOOLS), ROUTE_RENDER_WAIT);
}

/**
 * Both answers that registration depends on are in, and any registration they allow has had its
 * chance: the container and the bridge are loaded already, so it takes no more than a frame.
 */
async function decided() {
	await waitFor(
		() => expect(answered).toStrictEqual({ features: true, aiChoice: true }),
		ROUTE_RENDER_WAIT,
	);
	await act(async () => {
		await nextFrame();
		await nextFrame();
	});
}

describe("the page tools for a browser assistant", () => {
	it("register with the flag, the grant, an AI choice and WebMCP", async () => {
		serve({});
		setBrowserAssistantGrant(ACCOUNT, true);
		renderRouteAtWithRouter("/settings");

		await registeredTools();
		expect(openPageIds(liveOpenPage())).toContain("practice-setup");
	});

	it("register nothing without the grant, and register when the person grants it", async () => {
		serve({});
		renderRouteAtWithRouter("/settings");
		await decided();
		expect(liveNames()).toStrictEqual(new Set());

		act(() => setBrowserAssistantGrant(ACCOUNT, true));
		await registeredTools();
	});

	it("register nothing under No AI, and register after another choice", async () => {
		serve({ choice: "NO_AI" });
		setBrowserAssistantGrant(ACCOUNT, true);
		const { queryClient } = renderRouteAtWithRouter("/settings");
		await decided();
		expect(liveNames()).toStrictEqual(new Set());

		act(() => {
			queryClient.setQueryData(getAccountAiChoiceQueryKey({}), {
				choice: "IN_HOUSE_ONLY",
				updatedAt: new Date("2026-11-02T10:00:00Z"),
			});
		});
		await registeredTools();
	});

	it("register nothing while the flag is off, and register when it turns on", async () => {
		serve({ pageTools: false });
		setBrowserAssistantGrant(ACCOUNT, true);
		const { queryClient } = renderRouteAtWithRouter("/settings");
		await decided();
		expect(liveNames()).toStrictEqual(new Set());

		act(() => {
			queryClient.setQueryData(getUserFeaturesQueryKey(), mockFeatureFlags({ PAGE_TOOLS: true }));
		});
		await registeredTools();
	});

	it("unregister at once when another tab ends the grant", async () => {
		serve({});
		setBrowserAssistantGrant(ACCOUNT, true);
		renderRouteAtWithRouter("/settings");
		await registeredTools();

		// The other tab removes the key; this tab hears of it only through the `storage` event.
		window.localStorage.removeItem(GRANT_KEY);
		act(() => {
			window.dispatchEvent(new StorageEvent("storage", { key: GRANT_KEY, newValue: null }));
		});
		expect(liveNames()).toStrictEqual(new Set());
	});

	it("register again with the new list after a switch of the workspace", async () => {
		serve({});
		setBrowserAssistantGrant(ACCOUNT, true);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/settings");
		await registeredTools();
		const first = liveOpenPage();
		expect(openPageIds(first)).toContain("practice-setup");

		// The sidebar's workspace switcher: the settings page lists the workspace again to leave it.
		await user.click(
			await screen.findByRole("button", { name: /Acme/u, expanded: false }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("menuitem", { name: /Beta/u }));

		await waitFor(() => expect(first.signal.aborted).toBe(true), ROUTE_RENDER_WAIT);
		await registeredTools();
		await waitFor(() => expect(openPageIds(liveOpenPage())).not.toContain("practice-setup"));
		expect(openPageIds(liveOpenPage())).toContain("activity");
	});
});

describe("what the page tools read after a switch of the workspace", () => {
	it("holds nothing that the person wrote in the workspace before", async () => {
		serve({});
		setBrowserAssistantGrant(ACCOUNT, true);
		server.use(
			http.get("*/workspaces/:workspaceSlug/onboarding/me", () =>
				HttpResponse.json({
					...workspaceOnboarding(),
					aiChoice: "IN_HOUSE_ONLY",
					aiOptions: [
						{
							choice: "IN_HOUSE_ONLY",
							conversationReady: true,
							practiceReviewsReady: true,
							models: [],
						},
					],
				}),
			),
			...new ConversationFake("acme").handlers(),
			...new ConversationFake("beta").handlers(),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/conversation");
		await registeredTools();
		const composer = await screen.findByRole(
			"textbox",
			{ name: "Message Hephaestus" },
			ROUTE_RENDER_WAIT,
		);
		await user.type(composer, "Only for Acme");
		await expect(callTool(registered, "query", { kind: "textarea" })).resolves.toContain(
			"Only for Acme",
		);
		await act(async () =>
			router.navigate({ to: "/w/$workspaceSlug/people", params: { workspaceSlug: "acme" } }),
		);
		await waitFor(() => expect(composer.isConnected).toBe(false), ROUTE_RENDER_WAIT);

		await user.click(
			await screen.findByRole("button", { name: /Acme/u, expanded: false }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("menuitem", { name: /Beta/u }));
		await waitFor(
			() => expect(router.state.location.pathname).toBe("/w/beta/people"),
			ROUTE_RENDER_WAIT,
		);
		await registeredTools();

		const { agent } = await pageBridge();
		expect(agent.snapshot()).toContainEqual(
			expect.objectContaining({ value: "Only for Acme", offPage: true, actions: [] }),
		);
		const results = [
			await callTool(registered, "snapshot", {}),
			await callTool(registered, "query", { kind: "textarea" }),
			await act(async () =>
				callTool(registered, "act", { steps: [{ ref: "Change theme", action: "open" }] }),
			),
		];
		expect(results.filter((result) => result.includes("Only for Acme"))).toStrictEqual([]);
	});
});

/** Every request that MSW sees from now on, as method and path. */
function recordRequests(): { requests: Set<string>; stop: () => void } {
	const requests = new Set<string>();
	const record = ({ request }: { request: Request }) => {
		requests.add(`${request.method} ${new URL(request.url).pathname}`);
	};
	server.events.on("request:start", record);
	return { requests, stop: () => server.events.removeListener("request:start", record) };
}

/** The page that a navigation reached has rendered and asks for nothing more. */
async function settledAt(path: string, router: { state: { location: { pathname: string } } }) {
	await waitFor(() => expect(router.state.location.pathname).toBe(path), ROUTE_RENDER_WAIT);
	await waitFor(() => expect(document.title).toContain("People"), ROUTE_RENDER_WAIT);
	await act(async () => {
		await nextFrame();
		await nextFrame();
	});
}

describe("open_page", () => {
	it("sends no request that a click on the same link does not send", async () => {
		serve({});
		setBrowserAssistantGrant(ACCOUNT, true);
		const user = userEvent.setup();

		const byClick = renderRouteAtWithRouter("/settings");
		await registeredTools();
		const clicked = recordRequests();
		await user.click(await screen.findByRole("link", { name: "People" }, ROUTE_RENDER_WAIT));
		await settledAt("/w/acme/people", byClick.router);
		clicked.stop();
		// Unmounting the first app unregisters its tools, so the next open_page is the second app's.
		cleanup();
		expect(liveNames()).toStrictEqual(new Set());

		const byTool = renderRouteAtWithRouter("/settings");
		await registeredTools();
		const opened = recordRequests();
		expect(liveOpenPage().execute({ page: "teams" })).toMatchObject({ ok: true });
		await settledAt("/w/acme/people", byTool.router);
		opened.stop();

		const extra = [...opened.requests].filter((request) => !clicked.requests.has(request));
		expect(extra).toStrictEqual([]);
		expect(opened.requests.size).toBeGreaterThan(0);
	});
});
