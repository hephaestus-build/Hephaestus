import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, onTestFinished } from "vitest";
import { openSubject } from "@/areas/mentoring/conversations/question-subject";
import { exampleReference } from "@/stories/integrations/test-data";
import { openConversationPanel } from "@/test/open-conversation-panel";
import { toWire } from "@/test/to-wire";

import type { LearningResource, WorkspaceOnboarding } from "@/api/types.gen";
import { currentUser } from "@/mocks/fixtures/auth";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { directoryHandlers } from "@/test/confirm-sweep-fixtures";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(async () => {
	await loadRouteCode("/our-work", "/w/acme/people", "/w/acme/conversation");
	await import("@/app/shell/CommandPaletteContainer");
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
	conversationRefusal: "CHOICE_REQUIRED",
};

const PRACTICE: LearningResource = {
	key: "scope-one-reviewable-change",
	name: "Scope the change to one concern",
	type: "PRACTICE",
	summary: "A change does one thing.",
	source: "PAGE",
	helpsWith: [],
	helpedBy: [],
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
			HttpResponse.json([
				workspaceListItem("acme", {
					displayName: "Acme",
					practicesEnabled,
				}),
			]),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership(role)),
		),
		http.get("*/workspaces/:workspaceSlug", ({ params }) =>
			HttpResponse.json(workspaceListItem(String(params.workspaceSlug))),
		),
		http.get("*/workspaces/:workspaceSlug/onboarding/me", () => HttpResponse.json(onboarding)),
		http.get("*/workspaces/:workspaceSlug/my-reviews", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/:workspaceSlug/learning/resources", () =>
			HttpResponse.json([
				PRACTICE,
				{ ...PRACTICE, key: "a-guide", name: "A guide", type: "GUIDE" },
			]),
		),
		...directoryHandlers,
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
	it("finds a member's practice while they type, and opens it in Learning", async () => {
		mockWorkspace({ practicesEnabled: true });
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/our-work");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		const field = await openPalette();
		// Unsearched, the palette lists pages and actions only.
		expect(screen.queryByRole("group", { name: "Practices" })).toBeNull();
		await user.type(field, PRACTICE.name);
		const practices = await screen.findByRole("group", { name: "Practices" }, ROUTE_RENDER_WAIT);
		expect(within(practices).getByRole("option", { name: PRACTICE.name })).not.toBeNull();
		// A member gets no administration from data either.
		expect(screen.queryByRole("group", { name: "Learning resources" })).toBeNull();
		expect(screen.queryByRole("group", { name: "Members" })).toBeNull();

		// The practice page loads data this test does not serve, so it stops at the address.
		server.use(http.get("*/workspaces/acme/*", () => HttpResponse.json(null, { status: 503 })));
		await user.click(within(practices).getByRole("option", { name: PRACTICE.name }));
		await waitFor(() =>
			expect(router.state.location.pathname).toBe(`/w/acme/learning/resources/${PRACTICE.key}`),
		);
	});

	it("offers an admin the members page searched for the typed name", async () => {
		mockWorkspace({ role: "ADMIN" });
		server.use(
			http.get("*/workspaces/:workspaceSlug/learning/entries", () => HttpResponse.json([])),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/our-work");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "ada");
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
		const { router } = renderRouteAtWithRouter("/our-work");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await openPalette();
		expect(screen.queryByRole("group", { name: "Recent" })).toBeNull();
		await user.type(screen.getByRole("combobox", { name: "Search pages and actions" }), "teams");
		await user.keyboard("{Enter}");
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/people"));

		await openPalette();
		const recent = await screen.findByRole("group", { name: "Recent" }, ROUTE_RENDER_WAIT);
		expect(optionNames(recent)).toStrictEqual(["People"]);
		expect(optionNames()[0]).toBe("People");
	});
});

describe("Ask Hephaestus from the search", () => {
	it("opens the panel with the words as a draft, and sends nothing", async () => {
		const conversation = mockWorkspace();
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/people");
		await screen.findByRole("link", { name: /Mentoring/u }, ROUTE_RENDER_WAIT);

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

	it("appends to the open panel, focuses the draft and keeps the open work excluded", async () => {
		const conversation = mockWorkspace();
		const user = userEvent.setup();
		onTestFinished(openSubject("acme", { about: { itemId: "18" }, label: "#18" }));
		renderRouteAtWithRouter("/w/acme/people");
		await openConversationPanel(user);
		await user.type(
			await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT),
			"About my review:",
		);
		screen.getByText("About #18");
		await user.click(screen.getByRole("button", { name: "Do not ask about this work" }));
		expect(screen.queryByText("About #18")).toBeNull();
		// Search gives focus back to the control that had it. The question then still takes it to the draft.
		screen.getByRole("button", { name: "Close Ask Hephaestus" }).focus();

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
		expect(screen.queryByText("About #18")).toBeNull();
		expect(conversation.submissions).toStrictEqual([]);
	});

	it("opens the conversation page with the draft where the panel does not show", async () => {
		const conversation = mockWorkspace();
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/our-work");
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
		await expect(screen.findByText("No results")).resolves.not.toBeNull();
	});

	it.each([
		["No AI", NO_AI],
		["an unanswered AI choice", CHOICE_REQUIRED],
	])("is not offered under %s", async (_, onboarding) => {
		mockWorkspace({ onboarding });
		const user = userEvent.setup();
		renderRouteAtWithRouter("/our-work");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "quarterly bonus");
		await expect(screen.findByText("No results")).resolves.not.toBeNull();
		expect(screen.queryAllByRole("option")).toStrictEqual([]);
	});
});

/** The row that Enter runs now. */
function highlightedName() {
	const option = screen
		.queryAllByRole("option")
		.find((each) => each.getAttribute("aria-selected") === "true");
	return option?.querySelector("[data-slot=command-item-text]")?.textContent ?? option?.textContent;
}

describe("the highlight when no page matches", () => {
	it("is on Ask Hephaestus for a member, the one row", async () => {
		mockWorkspace();

		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/people");
		await screen.findByRole("link", { name: /Mentoring/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "quarterly bonus");

		await waitFor(() => expect(optionNames()).toStrictEqual(["Ask Hephaestus: “quarterly bonus”"]));
		expect(highlightedName()).toBe("Ask Hephaestus: “quarterly bonus”");
	});

	it("is on Ask Hephaestus for an admin, last, with the members search above it", async () => {
		mockWorkspace({ role: "ADMIN" });
		server.use(
			http.get("*/workspaces/:workspaceSlug/learning/entries", () => HttpResponse.json([])),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/people");
		await screen.findByRole("link", { name: /Mentoring/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "quarterly bonus");

		await waitFor(() =>
			expect(optionNames()).toStrictEqual([
				"Search members for “quarterly bonus”",
				"Ask Hephaestus: “quarterly bonus”",
			]),
		);
		await waitFor(() => expect(highlightedName()).toBe("Ask Hephaestus: “quarterly bonus”"));
		await user.keyboard("{ArrowUp}");
		expect(highlightedName()).toBe("Search members for “quarterly bonus”");
	});

	it.each([
		["a member", "MEMBER"],
		["an admin", "ADMIN"],
	] as const)("stays on the page that matches for %s", async (_, role) => {
		mockWorkspace({ role });
		server.use(
			http.get("*/workspaces/:workspaceSlug/learning/entries", () => HttpResponse.json([])),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/people");
		await screen.findByRole("link", { name: /Mentoring/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "teams");

		await waitFor(() => expect(optionNames().at(-1)).toBe("Ask Hephaestus: “teams”"));
		await waitFor(() => expect(highlightedName()).toBe("People"));
	});
});

const ROLES = [
	["a member", "MEMBER"],
	["an admin", "ADMIN"],
] as const;

/** Every request other than a read that goes out while the test runs, by method and path. */
function recordWrites(): string[] {
	const writes: string[] = [];
	const record = ({ request }: { request: Request }) => {
		if (request.method !== "GET") {
			writes.push(`${request.method} ${new URL(request.url).pathname}`);
		}
	};
	server.events.on("request:start", record);
	onTestFinished(() => {
		server.events.removeListener("request:start", record);
	});
	return writes;
}

/** The workspace for a role, with the page under the palette and an admin's names served. */
function mockRole(role: "MEMBER" | "ADMIN", onboarding: WorkspaceOnboarding = ANSWERS) {
	const conversation = mockWorkspace({ role, onboarding });
	server.use(http.get("*/workspaces/:workspaceSlug/learning/entries", () => HttpResponse.json([])));
	return conversation;
}

describe("Enter on Ask Hephaestus when no page matches", () => {
	it.each(ROLES)(
		"puts the words into the composer's draft for %s, and sends nothing",
		async (_, role) => {
			const conversation = mockRole(role);
			const user = userEvent.setup();
			renderRouteAtWithRouter("/w/acme/people");
			await screen.findByRole("link", { name: /Mentoring/u }, ROUTE_RENDER_WAIT);
			const field = await openPalette();
			await user.type(field, "quarterly bonus");
			await waitFor(() => expect(highlightedName()).toBe("Ask Hephaestus: “quarterly bonus”"));
			const writes = recordWrites();

			await user.keyboard("{Enter}");

			const composer = await screen.findByRole(
				"textbox",
				{ name: "Message Hephaestus" },
				ROUTE_RENDER_WAIT,
			);
			expect(composer).toHaveProperty("value", "quarterly bonus");
			expect(conversation.submissions).toStrictEqual([]);
			expect(writes).toStrictEqual([]);
		},
	);
});

describe("Ask Hephaestus in the search without an AI choice that answers", () => {
	it.each([
		["No AI", NO_AI],
		["an unanswered AI choice", CHOICE_REQUIRED],
	] as const)(
		"is not there for a member under %s, and Enter does nothing",
		async (_, onboarding) => {
			const conversation = mockRole("MEMBER", onboarding);
			const user = userEvent.setup();
			const { router } = renderRouteAtWithRouter("/w/acme/people");
			await screen.findByRole("heading", { level: 1, name: "People" }, ROUTE_RENDER_WAIT);
			const field = await openPalette();
			await user.type(field, "quarterly bonus");
			await screen.findByText("No results", undefined, ROUTE_RENDER_WAIT);
			const writes = recordWrites();

			await user.keyboard("{Enter}");

			expect(screen.queryAllByRole("option")).toStrictEqual([]);
			expect(router.state.location.href).toBe("/w/acme/people");
			expect(screen.getByRole("combobox", { name: "Search pages and actions" })).toHaveProperty(
				"value",
				"quarterly bonus",
			);
			expect(screen.queryByRole("textbox", { name: "Message Hephaestus" })).toBeNull();
			expect(conversation.submissions).toStrictEqual([]);
			expect(writes).toStrictEqual([]);
		},
	);

	it.each([
		["No AI", NO_AI],
		["an unanswered AI choice", CHOICE_REQUIRED],
	] as const)(
		"is not there for an admin under %s: Enter runs the members search, the one match",
		async (_, onboarding) => {
			const conversation = mockRole("ADMIN", onboarding);
			const user = userEvent.setup();
			const { router } = renderRouteAtWithRouter("/w/acme/people");
			await screen.findByRole("heading", { level: 1, name: "People" }, ROUTE_RENDER_WAIT);
			const field = await openPalette();
			await user.type(field, "quarterly bonus");
			await waitFor(() =>
				expect(optionNames()).toStrictEqual(["Search members for “quarterly bonus”"]),
			);
			expect(highlightedName()).toBe("Search members for “quarterly bonus”");
			const writes = recordWrites();
			// The members page loads data this test does not serve, so it stops at the address.
			server.use(http.get("*/workspaces/acme/*", () => HttpResponse.json(null, { status: 503 })));

			await user.keyboard("{Enter}");

			await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/admin/members"));
			expect(screen.queryByRole("textbox", { name: "Message Hephaestus" })).toBeNull();
			expect(conversation.submissions).toStrictEqual([]);
			expect(writes).toStrictEqual([]);
		},
	);
});

it("reads the personal reviews again each time, and opens one over the current workspace page", async () => {
	// Without the question row, a search that nothing matches says that it still reads.
	mockWorkspace({ practicesEnabled: true, onboarding: NO_AI });
	const reviewId = "6c2a1585-8d81-46d4-b8f4-224736b680d7";
	const reference = exampleReference({
		provider: "GITHUB",
		kind: "github.pull_request",
		id: "42",
		title: "Retry a timed out payment",
		path: "acme/api",
	});
	let answer = Promise.resolve();
	server.use(
		http.get("*/workspaces/acme/practices/reviewed", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/my-reviews", async () => {
			await answer;
			return HttpResponse.json({
				content: [
					{
						reviewId,
						itemId: "42",
						createdAt: "2026-03-21T08:20:00Z",
						reference: toWire(reference),
						status: "COMPLETE",
					},
				],
			});
		}),
		http.get("*/workspaces/acme/teams", () => new HttpResponse(null, { status: 503 })),
		http.get(
			"*/workspaces/acme/evaluation/traces/mine/:id",
			() => new HttpResponse(null, { status: 404 }),
		),
	);
	const user = userEvent.setup();
	const { router } = renderRouteAtWithRouter("/w/acme/people");
	await screen.findByRole("link", { name: /Mentoring/u }, ROUTE_RENDER_WAIT);
	await user.type(await openPalette(), "payment");
	await screen.findByRole("group", { name: "My reviews" }, ROUTE_RENDER_WAIT);

	// The person can lose the work in between, so the earlier answer never shows while it reads again.
	const held = deferred();
	answer = held.promise;
	await user.keyboard("{Escape}{Escape}");
	await waitFor(() => expect(screen.queryByRole("combobox")).toBeNull());
	await user.type(await openPalette(), "payment");
	await screen.findByText("Searching…");
	held.resolve();
	const matches = await screen.findByRole("group", { name: "My reviews" }, ROUTE_RENDER_WAIT);
	await user.click(within(matches).getByRole("option", { name: /payment/iu }));
	await waitFor(() =>
		expect(router.state.location.maskedLocation?.pathname).toBe(`/w/acme/reviews/${reviewId}`),
	);
	expect(router.state.location.pathname).toBe("/w/acme/people");
});

const tool = (key: string) => ({ key, name: key, activities: [], placeKinds: [], types: [] });

describe("places by name", () => {
	const acme = "*/workspaces/acme";
	const place = { id: "19", name: "web", complete: true, teamIds: [] };

	it("finds a repository and a project by their paths, and opens Work narrowed to the chosen one", async () => {
		mockWorkspace();
		server.use(
			http.get(`${acme}/tools`, () => HttpResponse.json([tool("GITHUB"), tool("GITLAB")])),
			http.get(`${acme}/work/github/repositories`, () =>
				HttpResponse.json([
					{ ...place, server: "github.com", url: "https://github.com/atlas/web" },
				]),
			),
			http.get(`${acme}/work/gitlab/projects`, () =>
				HttpResponse.json([{ ...place, id: "7", server: "gitlab.com", path: "harbor/web" }]),
			),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/our-work");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "web");
		const projects = await screen.findByRole("group", { name: "Projects" }, ROUTE_RENDER_WAIT);
		expect(optionNames(projects)).toStrictEqual(["harbor/web"]);
		const repositories = screen.getByRole("group", { name: "Repositories" });
		expect(optionNames(repositories)).toStrictEqual(["atlas/web"]);

		// The Work page loads data this test does not serve, so it stops at the address.
		server.use(http.get("*/workspaces/acme/*", () => HttpResponse.json(null, { status: 503 })));
		await user.click(within(repositories).getByRole("option", { name: "atlas/web" }));
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/work"));
		expect(router.state.location.search).toMatchObject({
			view: "workspace",
			tool: "github",
			repository: "19",
		});
	});

	it("reads no list of a tool that the reader cannot see, and names the list that failed", async () => {
		// Without the question row, a search that nothing matches says what it could not load.
		mockWorkspace({ onboarding: NO_AI });
		const projectReads: string[] = [];
		server.use(
			http.get(`${acme}/tools`, () => HttpResponse.json([tool("GITHUB")])),
			http.get(`${acme}/work/github/repositories`, () => HttpResponse.json(null, { status: 500 })),
			http.get(`${acme}/work/gitlab/projects`, ({ request }) => {
				projectReads.push(request.url);
				return HttpResponse.json([]);
			}),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/our-work");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "nothing has this name");
		await screen.findByText(
			"Hephaestus could not load repositories. Try again.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(projectReads).toStrictEqual([]);
	});
});
