import { createBrowserHistory } from "@tanstack/react-router";
import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type RequestHandler } from "msw";
import { afterEach, beforeAll, beforeEach, expect, it } from "vitest";
import { openConversationPanel } from "@/test/open-conversation-panel";

import type { WorkspaceMembership } from "@/api/types.gen";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const PROFILE = "/w/acme/profile";
const ACTIVITY = "/w/acme/work?view=yours";
const CONVERSATION = "/w/acme/conversation";
const LINKED_MESSAGE = `${CONVERSATION}?entry=e0000000-0000-4000-8000-000000000001`;
const SETTINGS = "/w/acme/admin/settings";
const ORIGIN = "/about?source=standalone#top";

// The conversation is a tab of Mentoring, also when a link names one of its messages.
const destinations = [PROFILE, CONVERSATION, LINKED_MESSAGE, "/our-work"];
const adminDestinations = [
	SETTINGS,
	"/w/acme/admin/audit",
	"/w/acme/admin/practices/reviews/overview",
];
// Home is the workspace, which opens on the conversation.
const pages = [
	{ page: "/usage", origin: ORIGIN, parent: "Home", target: CONVERSATION },
	{ page: "/unsubscribe?token=t0", origin: ORIGIN, parent: "Home", target: CONVERSATION },
];
const adminPages = [
	{
		page: "/w/acme/admin/integrations/failed-events",
		origin: ORIGIN,
		parent: "Integrations",
		target: "/w/acme/admin/integrations",
	},
];
const backCases = [
	...pages.map((row) => ({ ...row, role: "MEMBER" as const })),
	...adminPages.map((row) => ({ ...row, role: "ADMIN" as const })),
];

beforeAll(
	async () =>
		loadRouteCode(
			...backCases.map(({ page }) => page),
			...destinations,
			...adminDestinations,
			CONVERSATION,
			"/",
			"/w/acme/",
			ACTIVITY,
		),
	ROUTE_RENDER_WAIT.timeout,
);

function memberAs(role: WorkspaceMembership["role"]) {
	const membership = ownMembership(role);
	return http.get("*/workspaces/acme/members/me", () =>
		HttpResponse.json({ ...membership, account: { ...membership.account, identities: [] } }),
	);
}

let workspaceHandlers: RequestHandler[] = [];

beforeEach(() => {
	const conversation = new ConversationFake();
	conversation.add({ kind: "ANSWER", text: "Your message" });
	const acme = workspaceListItem("acme", { practicesEnabled: true });
	workspaceHandlers = [
		http.get("*/workspaces", () => HttpResponse.json([acme])),
		http.get("*/workspaces/acme", () => HttpResponse.json(acme)),
		http.get("*/workspaces/acme/reviews/readiness", () =>
			HttpResponse.json({ blocker: null, events: [] }),
		),
		http.get("*/workspaces/acme/reviews/questions", () =>
			HttpResponse.json({ questions: [], entries: [], otherFindings: 0 }),
		),
		http.get("*/workspaces/acme/learning/outcomes", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/learning/resources", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/plans/goals", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/practices/feedback/practice-page", () => HttpResponse.json([])),
		// Search lists the reader's reviews when it opens.
		http.get("*/workspaces/acme/my-reviews", () => HttpResponse.json({ content: [] })),
		http.get("*/user/slack/preferences", () => HttpResponse.json({ workspaces: [] })),
		http.get("*/legal-overrides/:page", () => HttpResponse.text("Legal information.")),
		...conversation.handlers(),
	];
	server.use(memberAs("MEMBER"), ...workspaceHandlers);
});

function notFound() {
	return HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
}

/**
 * Gives the reader a role in acme. Back reads none of an admin page's data, so for an admin every
 * other read of the workspace answers 404 and the page shows its error state under the header.
 */
function signInAs(role: WorkspaceMembership["role"]) {
	if (role === "ADMIN") {
		server.use(http.get("*/workspaces/acme/*", notFound));
	}
	server.use(memberAs(role), ...workspaceHandlers);
}

let history: ReturnType<typeof createBrowserHistory> | undefined;

function openPage(path: string) {
	// Each case starts a new app-history segment at the end of jsdom's shared session history.
	window.history.pushState(null, "", path);
	const initialLength = window.history.length;
	history = createBrowserHistory();
	const { router } = renderRouteAtWithRouter(history);
	return { router, initialLength };
}

afterEach(() => {
	history?.destroy();
	history = undefined;
	window.history.replaceState(null, "", "/");
});

async function expectBackAndForward(
	{ router, initialLength }: ReturnType<typeof openPage>,
	origin: string,
	page: string,
) {
	const user = userEvent.setup();
	const back = await screen.findByRole("button", { name: "Back" }, ROUTE_RENDER_WAIT);
	expect(window.history).toHaveLength(initialLength + 1);
	await user.click(back);
	await waitFor(() => expect(router.state.resolvedLocation?.href).toBe(origin), ROUTE_RENDER_WAIT);

	act(() => window.history.forward());
	await screen.findByRole("button", { name: "Back" }, ROUTE_RENDER_WAIT);
	expect(router.state.location.href).toBe(page);
	act(() => window.history.back());
	await waitFor(() => expect(router.state.resolvedLocation?.href).toBe(origin), ROUTE_RENDER_WAIT);
	expect(window.history).toHaveLength(initialLength + 1);
}

it.each([
	...destinations.map((page) => ({ page, role: "MEMBER" as const })),
	...adminDestinations.map((page) => ({ page, role: "ADMIN" as const })),
])("opens $page as a top-level destination without a parent action", async ({ page, role }) => {
	signInAs(role);
	openPage(page);
	await screen.findByRole("heading", { level: 1 }, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("button", { name: /^Back$/u })).toBeNull();
	expect(screen.queryByRole("link", { name: /^Back to /u })).toBeNull();
});

it.each(backCases)(
	"returns from $page to the in-app origin and leaves browser Back and Forward working",
	async ({ page, origin, role }) => {
		signInAs(role);
		const view = openPage(origin);
		await screen.findByRole("heading", { level: 1 }, ROUTE_RENDER_WAIT);
		await act(async () => view.router.navigate({ href: page }));
		await expectBackAndForward(view, origin, page);
	},
);

it("opens the full conversation from the panel without a way back beside its title", async () => {
	const user = userEvent.setup();
	const { router } = openPage(ACTIVITY);
	await openConversationPanel(user);
	await user.click(
		await screen.findByRole("button", { name: "Open full page" }, ROUTE_RENDER_WAIT),
	);
	await waitFor(
		() => expect(router.state.resolvedLocation?.href).toBe(CONVERSATION),
		ROUTE_RENDER_WAIT,
	);
	await screen.findByRole("heading", { level: 1, name: "Mentoring" }, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("button", { name: /^Back$/u })).toBeNull();
});

it.each(backCases)(
	"replaces a cold link to $page with its named parent",
	async ({ page, parent, target, role }) => {
		signInAs(role);
		const user = userEvent.setup();
		const { router, initialLength } = openPage(page);
		const back = await screen.findByRole("link", { name: `Back to ${parent}` }, ROUTE_RENDER_WAIT);
		expect(window.history).toHaveLength(initialLength);

		await user.click(back);
		await waitFor(
			() => expect(router.state.resolvedLocation?.href).toBe(target),
			ROUTE_RENDER_WAIT,
		);
		expect(window.history).toHaveLength(initialLength);
	},
);

it.each(["/w/other/profile", "//example.com", "javascript:alert(1)", "%2F%2Fexample.com"])(
	"goes to the named parent for a return address of %s",
	async (returnTo) => {
		signInAs("MEMBER");
		const user = userEvent.setup();
		const { router } = openPage(`/usage?returnTo=${encodeURIComponent(returnTo)}`);
		await user.click(await screen.findByRole("link", { name: "Back to Home" }, ROUTE_RENDER_WAIT));
		await waitFor(
			() => expect(router.state.resolvedLocation?.href).toBe(CONVERSATION),
			ROUTE_RENDER_WAIT,
		);
	},
);
