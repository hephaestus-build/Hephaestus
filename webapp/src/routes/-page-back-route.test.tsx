import { createBrowserHistory } from "@tanstack/react-router";
import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";

import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { OVERVIEW_FIXTURE } from "@/stories/practice-profile-story-mock-data";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const PROFILE = "/w/acme/practice-profile";
const ACTIVITY = "/w/acme/activity";
const CONVERSATION = "/w/acme/conversation";
const DIGEST = `${CONVERSATION}?entry=e0000000-0000-4000-8000-000000000001`;
const ORIGIN = "/about?source=standalone#about-team-heading";

const pages = [
	["/product-feedback", "Home", PROFILE],
	["/settings#preferences", "Home", PROFILE],
	["/privacy", "Home", PROFILE],
	["/imprint", "Home", PROFILE],
	["/about", "Home", PROFILE],
	["/our-work", "Home", PROFILE],
	[CONVERSATION, "workspace home", PROFILE],
	[DIGEST, "Practice profile", PROFILE],
	[PROFILE, "Activity", ACTIVITY],
] as const;

beforeAll(
	async () => loadRouteCode(...pages.map(([page]) => page), "/", "/w/acme/", ACTIVITY),
	ROUTE_RENDER_WAIT.timeout,
);

beforeEach(() => {
	const conversation = new ConversationFake();
	conversation.add({ kind: "ANSWER", text: "Your weekly digest" });
	const membership = ownMembership();
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
		),
		http.get("*/workspaces/acme/members/me", () =>
			HttpResponse.json({ ...membership, account: { ...membership.account, identities: [] } }),
		),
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
	);
});

let history: ReturnType<typeof createBrowserHistory> | undefined;

function openPage(path: string) {
	// Each case starts a new app-history segment at the end of jsdom's shared session history.
	window.history.pushState(null, "", path);
	history = createBrowserHistory();
	return renderRouteAtWithRouter(history).router;
}

afterEach(() => {
	history?.destroy();
	history = undefined;
	window.history.replaceState(null, "", "/");
});

describe.each(pages)("Back on %s", (page, parent, resolvedTarget) => {
	it("returns to the in-app origin and leaves browser Back and Forward working", async () => {
		const user = userEvent.setup();
		const origin =
			page === CONVERSATION ? ACTIVITY : page === "/about" ? "/privacy#notice" : ORIGIN;
		const router = openPage(origin);
		const before = window.history.length;
		if (page === CONVERSATION) {
			await user.click(
				await screen.findByRole("button", { name: "Ask Hephaestus" }, ROUTE_RENDER_WAIT),
			);
			await user.click(
				await screen.findByRole("button", { name: "Open full page" }, ROUTE_RENDER_WAIT),
			);
		} else {
			await screen.findByRole("heading", { level: 1 }, ROUTE_RENDER_WAIT);
			await act(async () => router.navigate({ href: page }));
		}

		const back = await screen.findByRole("button", { name: "Back" }, ROUTE_RENDER_WAIT);
		expect(window.history.length).toBe(before + 1);
		await user.click(back);
		await waitFor(
			() => expect(router.state.resolvedLocation?.href).toBe(origin),
			ROUTE_RENDER_WAIT,
		);

		act(() => window.history.forward());
		await screen.findByRole("button", { name: "Back" }, ROUTE_RENDER_WAIT);
		expect(router.state.location.href).toBe(page);
		act(() => window.history.back());
		await waitFor(
			() => expect(router.state.resolvedLocation?.href).toBe(origin),
			ROUTE_RENDER_WAIT,
		);
		expect(window.history.length).toBe(before + 1);
	});

	it("replaces a cold link with its named parent", async () => {
		const user = userEvent.setup();
		const router = openPage(page);
		const before = window.history.length;
		const back = await screen.findByRole(
			"button",
			{ name: `Back to ${parent}` },
			ROUTE_RENDER_WAIT,
		);
		expect(window.history.length).toBe(before);

		await user.click(back);
		await waitFor(
			() => expect(router.state.resolvedLocation?.href).toBe(resolvedTarget),
			ROUTE_RENDER_WAIT,
		);
		expect(window.history.length).toBe(before);
	});
});

it.each([
	[
		"/w/acme/practice-profile?feedback=all#feedback",
		"Practice profile",
		`${PROFILE}?feedback=all#feedback`,
	],
	["/w/other/practice-profile", "workspace home", PROFILE],
	["//example.com", "workspace home", PROFILE],
])("checks a conversation return address of %s", async (returnTo, parent, resolvedTarget) => {
	const user = userEvent.setup();
	const router = openPage(`${CONVERSATION}?returnTo=${encodeURIComponent(returnTo)}`);
	await user.click(
		await screen.findByRole("button", { name: `Back to ${parent}` }, ROUTE_RENDER_WAIT),
	);
	await waitFor(
		() => expect(router.state.resolvedLocation?.href).toBe(resolvedTarget),
		ROUTE_RENDER_WAIT,
	);
});
