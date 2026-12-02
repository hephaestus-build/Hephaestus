import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import type { WorkspaceOnboarding } from "@/api/types.gen";
import { currentUser } from "@/mocks/fixtures/auth";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { focusedChanges } from "@/stories/practice-detail-story-mock-data";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(async () => {
	await loadRouteCode("/settings", "/w/acme/teams", "/w/acme/conversation");
	await import("@/routes/-CommandPaletteContainer");
}, ROUTE_RENDER_WAIT.timeout);

/** Hephaestus answers this member: they chose in-house models, and one is ready. */
const ANSWERS: WorkspaceOnboarding = {
	...workspaceOnboarding(),
	aiChoice: "IN_HOUSE_ONLY",
	aiOptions: [
		{ choice: "IN_HOUSE_ONLY", conversationReady: true, practiceReviewsReady: true, models: [] },
	],
};

const NO_AI: WorkspaceOnboarding = {
	...workspaceOnboarding(),
	aiChoice: "NO_AI",
	conversationRefusal: "NO_AI",
};

const CHOICE_REQUIRED: WorkspaceOnboarding = {
	...workspaceOnboarding(),
	aiChoiceRequired: true,
	conversationRefusal: "CHOICE_REQUIRED",
};

function mockWorkspace({
	role = "MEMBER",
	onboarding = ANSWERS,
	practicesEnabled = false,
}: {
	role?: "MEMBER" | "ADMIN";
	onboarding?: WorkspaceOnboarding;
	practicesEnabled?: boolean;
} = {}) {
	const conversation = new ConversationFake("acme");
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { displayName: "Acme", practicesEnabled })]),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership(role)),
		),
		http.get("*/workspaces/:workspaceSlug/onboarding/me", () => HttpResponse.json(onboarding)),
		http.get("*/workspaces/:workspaceSlug/practices/standings", () =>
			HttpResponse.json([focusedChanges]),
		),
		// Get started reads it where practice reviews are on; it is not under test here.
		http.get("*/workspaces/:workspaceSlug/practice-profile/overview", () =>
			HttpResponse.json(null, { status: 503 }),
		),
		...conversation.handlers(),
	);
	return conversation;
}

async function openPalette() {
	act(() => {
		fireEvent.keyDown(document.body, { key: "k", code: "KeyK", ctrlKey: true });
	});
	return screen.findByRole("combobox", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT);
}

/** Each row's name, without the key cap that a shortcut adds to its text. */
function optionNames(container: HTMLElement = document.body) {
	return within(container)
		.queryAllByRole("option")
		.map(
			(option) =>
				option.querySelector("[data-slot=command-item-text]")?.textContent ?? option.textContent,
		);
}

describe("practices by name", () => {
	it("finds a member's practice while they type, and opens its practice page", async () => {
		mockWorkspace({ practicesEnabled: true });
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		const field = await openPalette();
		// Unsearched, the palette lists pages and actions only.
		expect(screen.queryByRole("group", { name: "Practices" })).toBeNull();
		await user.type(field, focusedChanges.name);
		const practices = await screen.findByRole("group", { name: "Practices" }, ROUTE_RENDER_WAIT);
		expect(within(practices).getByRole("option", { name: focusedChanges.name })).not.toBeNull();
		// A member gets no administration from data either.
		expect(screen.queryByRole("group", { name: "Practice settings" })).toBeNull();
		expect(screen.queryByRole("group", { name: "Members" })).toBeNull();

		// The practice page loads data this test does not serve, so it stops at the address.
		server.use(http.get("*/workspaces/acme/*", () => HttpResponse.json(null, { status: 503 })));
		await user.click(within(practices).getByRole("option", { name: focusedChanges.name }));
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/practice-profile"));
		expect(router.state.location.searchStr).toBe(`?detail=practice:${focusedChanges.slug}`);
	});

	it("offers an admin the members page searched for the typed name", async () => {
		mockWorkspace({ role: "ADMIN" });
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices", () => HttpResponse.json([])),
			http.get("*/workspaces/:workspaceSlug/repositories", () => HttpResponse.json(["acme/api"])),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "acme/api");
		const repositories = await screen.findByRole(
			"group",
			{ name: "Repositories" },
			ROUTE_RENDER_WAIT,
		);
		expect(within(repositories).getByRole("option", { name: "acme/api" })).not.toBeNull();

		await user.clear(screen.getByRole("combobox", { name: "Search pages and actions" }));
		await user.type(screen.getByRole("combobox", { name: "Search pages and actions" }), "ada");
		const members = screen.getByRole("group", { name: "Members" });
		server.use(http.get("*/workspaces/acme/*", () => HttpResponse.json(null, { status: 503 })));
		await user.click(within(members).getByRole("option", { name: "Search members for “ada”" }));
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/admin/members"));
		expect(router.state.location.search).toMatchObject({ q: "ada" });
	});
});

describe("recent pages", () => {
	beforeEach(() => {
		window.localStorage.clear();
	});

	it("lists the pages opened from the palette first, and drops one the person cannot open", async () => {
		mockWorkspace();
		// An admin page from before the person lost the role.
		window.localStorage.setItem(
			`hephaestus:recent-pages:${String(currentUser.id)}`,
			JSON.stringify(["members"]),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await openPalette();
		expect(screen.queryByRole("group", { name: "Recent" })).toBeNull();
		await user.type(screen.getByRole("combobox", { name: "Search pages and actions" }), "teams");
		server.use(
			http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json(null, { status: 503 })),
		);
		await user.keyboard("{Enter}");
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/teams"));

		await openPalette();
		const recent = await screen.findByRole("group", { name: "Recent" }, ROUTE_RENDER_WAIT);
		expect(optionNames(recent)).toStrictEqual(["Teams"]);
		expect(optionNames()[0]).toBe("Teams");
	});
});

describe("Ask Hephaestus from the search", () => {
	it("opens the panel with the words as a draft, and sends nothing", async () => {
		const conversation = mockWorkspace();
		server.use(
			http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json(null, { status: 503 })),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/teams");
		await screen.findByRole("button", { name: "Ask Hephaestus" }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "team");
		// With matches, the question is the last row.
		await waitFor(() => expect(optionNames().at(-1)).toBe("Ask Hephaestus: “team”"));
		await user.keyboard("s that review my work?");
		// With none, it is the one row, and Enter asks.
		await waitFor(() =>
			expect(optionNames()).toStrictEqual(["Ask Hephaestus: “teams that review my work?”"]),
		);
		await user.keyboard("{Enter}");

		const composer = await screen.findByRole(
			"textbox",
			{ name: "Message Hephaestus" },
			ROUTE_RENDER_WAIT,
		);
		expect(composer).toHaveProperty("value", "teams that review my work?");
		// The test's screen has no fine pointer, as a touch screen: the composer still takes focus.
		await waitFor(() => expect(document.activeElement).toBe(composer));
		expect(conversation.submissions).toStrictEqual([]);
	});

	it("puts the draft into a panel that is already open, and focuses its composer", async () => {
		const conversation = mockWorkspace();
		server.use(
			http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json(null, { status: 503 })),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/teams");
		await user.click(
			await screen.findByRole("button", { name: "Ask Hephaestus" }, ROUTE_RENDER_WAIT),
		);
		await user.type(
			await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT),
			"About my review:",
		);

		await user.type(await openPalette(), "why Not met?");
		await user.click(await screen.findByRole("option", { name: "Ask Hephaestus: “why Not met?”" }));

		await waitFor(() =>
			expect(screen.getByRole("textbox", { name: "Message Hephaestus" })).toHaveProperty(
				"value",
				"About my review:\n\nwhy Not met?",
			),
		);
		const composer = screen.getByRole("textbox", { name: "Message Hephaestus" });
		await waitFor(() => expect(document.activeElement).toBe(composer));
		expect(conversation.submissions).toStrictEqual([]);
	});

	it("opens the conversation page with the draft where the panel does not show", async () => {
		const conversation = mockWorkspace();
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "what is a practice?");
		await user.click(
			await screen.findByRole("option", { name: "Ask Hephaestus: “what is a practice?”" }),
		);

		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/conversation"));
		const composer = await screen.findByRole(
			"textbox",
			{ name: "Message Hephaestus" },
			ROUTE_RENDER_WAIT,
		);
		expect(composer).toHaveProperty("value", "what is a practice?");
		expect(conversation.submissions).toStrictEqual([]);
	});

	it("is not offered on the conversation page, whose composer is on screen", async () => {
		mockWorkspace();
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/conversation");
		await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "quarterly bonus");
		await expect(screen.findByText("No commands match")).resolves.not.toBeNull();
	});

	it.each([
		["No AI", NO_AI],
		["an unanswered AI choice", CHOICE_REQUIRED],
	])("is not offered under %s", async (_, onboarding) => {
		mockWorkspace({ onboarding });
		const user = userEvent.setup();
		renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "quarterly bonus");
		await expect(screen.findByText("No commands match")).resolves.not.toBeNull();
		expect(screen.queryAllByRole("option")).toStrictEqual([]);
	});
});
