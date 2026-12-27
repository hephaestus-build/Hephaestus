import { createBrowserHistory } from "@tanstack/react-router";
import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type RequestHandler } from "msw";
import { afterEach, beforeAll, beforeEach, expect, it } from "vitest";
import { openConversationPanel } from "@/test/open-conversation-panel";

import type { WorkspaceMembership } from "@/api/types.gen";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { OVERVIEW_FIXTURE } from "@/stories/practice-profile-story-mock-data";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const PROFILE = "/w/acme/practice-profile";
const ACTIVITY = "/w/acme/activity";
const CONVERSATION = "/w/acme/conversation";
const LINKED_MESSAGE = `${CONVERSATION}?entry=e0000000-0000-4000-8000-000000000001`;
const SETTINGS = "/w/acme/admin/settings";
const OPERATOR_SETTINGS = "/w/tutors/admin/settings";
const WORKSPACES = "/admin/workspaces";
const ORIGIN = "/about?source=standalone#about-team-heading";

const destinations = [PROFILE, "/settings#preferences", "/our-work", "/product-feedback"];
const pages = [
	{ page: "/privacy", origin: ORIGIN, parent: "Home", target: PROFILE },
	{ page: "/imprint", origin: ORIGIN, parent: "Home", target: PROFILE },
	{ page: "/about", origin: "/privacy#notice", parent: "Home", target: PROFILE },
	{ page: LINKED_MESSAGE, origin: ORIGIN, parent: "Practice profile", target: PROFILE },
	{ page: "/usage", origin: ORIGIN, parent: "Home", target: PROFILE },
	{ page: "/unsubscribe?token=t0", origin: ORIGIN, parent: "Home", target: PROFILE },
];
const adminPages = [
	...["scm", "slack", "outline"].map((tool) => ({
		page: `/w/acme/admin/integrations/${tool}`,
		origin: ORIGIN,
		parent: "Integrations",
		target: "/w/acme/admin/integrations",
	})),
	{ page: SETTINGS, origin: ORIGIN, parent: "workspace home", target: PROFILE },
	{
		page: "/w/acme/admin/audit",
		origin: ORIGIN,
		parent: "Workspace settings",
		target: SETTINGS,
	},
	{
		page: "/w/acme/admin/practices/reviews/overview",
		origin: ORIGIN,
		parent: "Workspace settings",
		target: SETTINGS,
	},
];
const backCases = [
	...pages.map((row) => ({ ...row, role: "MEMBER" as const })),
	...adminPages.map((row) => ({ ...row, role: "ADMIN" as const })),
];
const conversationPage = {
	page: CONVERSATION,
	parent: "workspace home",
	target: PROFILE,
	role: "MEMBER" as const,
};

beforeAll(
	async () =>
		loadRouteCode(
			...backCases.map(({ page }) => page),
			...destinations,
			CONVERSATION,
			"/",
			"/w/acme/",
			ACTIVITY,
			WORKSPACES,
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
		http.get("*/workspaces/acme/practice-profile/overview", () =>
			HttpResponse.json(OVERVIEW_FIXTURE),
		),
		http.get("*/workspaces/acme/practice-groups/standings", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/practices/standings", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/practices/reviewed", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/practices/feedback/practice-page", () => HttpResponse.json([])),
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

it.each(destinations)(
	"opens %s as a top-level destination without a parent action",
	async (page) => {
		signInAs("MEMBER");
		openPage(page);
		await screen.findByRole("heading", { level: 1 }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: /^Back$/u })).toBeNull();
		expect(screen.queryByRole("link", { name: /^Back to /u })).toBeNull();
	},
);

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

it("returns from the full conversation to the page that opened the conversation from search", async () => {
	const user = userEvent.setup();
	const view = openPage(ACTIVITY);
	await openConversationPanel(user);
	await user.click(
		await screen.findByRole("button", { name: "Open full page" }, ROUTE_RENDER_WAIT),
	);
	await expectBackAndForward(view, ACTIVITY, CONVERSATION);
});

it.each([...backCases, conversationPage])(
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

function openOperatorSettings() {
	// The operator belongs to acme only. Tutors appears in the instance list.
	const tutors = workspaceListItem("tutors", { id: 2, displayName: "Tutors" });
	server.use(
		http.get("*/workspaces/tutors", () => HttpResponse.json(tutors)),
		http.get("*/workspaces/tutors/members/me", () =>
			HttpResponse.json({ status: 403 }, { status: 403 }),
		),
		http.get("*/workspaces/tutors/*", notFound),
		http.get("*/admin/settings/public-activity", () =>
			HttpResponse.json({ allowed: true, etag: '"1"' }),
		),
		http.get("*/admin/settings/silent-mode", () =>
			HttpResponse.json({ etag: "1", engaged: false }),
		),
		http.get("*/admin/workspaces", () => HttpResponse.json([tutors])),
	);
	return openPage(OPERATOR_SETTINGS);
}

it("replaces a cold settings link with Workspaces for an operator without membership", async () => {
	const user = userEvent.setup();
	const { router, initialLength } = openOperatorSettings();
	const back = await screen.findByRole("link", { name: "Back to Workspaces" }, ROUTE_RENDER_WAIT);
	await user.click(back);
	await waitFor(
		() => expect(router.state.resolvedLocation?.href).toBe(WORKSPACES),
		ROUTE_RENDER_WAIT,
	);
	expect(window.history).toHaveLength(initialLength);
});

it("returns the operator through history after reopening settings from Workspaces", async () => {
	const user = userEvent.setup();
	const view = openOperatorSettings();
	await user.click(await screen.findByRole("link", { name: /^Back to /u }, ROUTE_RENDER_WAIT));
	await user.click(
		await screen.findByRole("link", { name: "Open administration of Tutors" }, ROUTE_RENDER_WAIT),
	);
	await expectBackAndForward(view, WORKSPACES, OPERATOR_SETTINGS);
});

it("gives the settings of a suspended workspace no Back, because every workspace page leads there", async () => {
	signInAs("ADMIN");
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { status: "SUSPENDED" })]),
		),
	);
	openPage(SETTINGS);
	await screen.findByRole("button", { name: "Resume workspace" }, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("button", { name: /^Back/u })).toBeNull();
	expect(screen.queryByRole("link", { name: /^Back to /u })).toBeNull();
});

it.each([
	[
		"/w/acme/practice-profile?feedback=all#feedback",
		"Practice profile",
		`${PROFILE}?feedback=all#feedback`,
	],
	["/w/other/practice-profile", "workspace home", PROFILE],
	["//example.com", "workspace home", PROFILE],
	["javascript:alert(1)", "workspace home", PROFILE],
	["%2F%2Fexample.com", "workspace home", PROFILE],
	["/w/acme/../other/practice-profile", "workspace home", PROFILE],
])("checks a conversation return address of %s", async (returnTo, parent, resolvedTarget) => {
	const user = userEvent.setup();
	const { router } = openPage(`${CONVERSATION}?returnTo=${encodeURIComponent(returnTo)}`);
	await user.click(
		await screen.findByRole("link", { name: `Back to ${parent}` }, ROUTE_RENDER_WAIT),
	);
	await waitFor(
		() => expect(router.state.resolvedLocation?.href).toBe(resolvedTarget),
		ROUTE_RENDER_WAIT,
	);
});
