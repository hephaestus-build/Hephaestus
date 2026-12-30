import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, onTestFinished } from "vitest";
import { getActivityFacetsQueryKey } from "@/api/@tanstack/react-query.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { openConversationPanel } from "@/test/open-conversation-panel";
import { toWire } from "@/test/to-wire";

import type {
	ConnectionDetail,
	ConnectionSyncStatus,
	GitLabRepositorySelection,
	IntegrationCatalogEntry,
	SyncResourceState,
	Workspace,
	WorkspaceOnboarding,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { currentUser } from "@/mocks/fixtures/auth";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { focusedChanges } from "@/stories/practice-detail-story-mock-data";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(async () => {
	await loadRouteCode(
		"/product-feedback",
		"/w/acme/people",
		"/w/acme/conversation",
		"/w/acme/admin/integrations/scm",
	);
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
	conversationRefusal: "CHOICE_REQUIRED",
};

function mockWorkspace({
	role = "MEMBER",
	onboarding = ANSWERS,
	practicesEnabled = false,
	provider = "GITHUB",
}: {
	role?: "MEMBER" | "ADMIN";
	onboarding?: WorkspaceOnboarding;
	practicesEnabled?: boolean;
	provider?: "GITHUB" | "GITLAB";
} = {}) {
	const conversation = new ConversationFake("acme");
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([
				workspaceListItem("acme", {
					displayName: "Acme",
					practicesEnabled,
					sites: [
						exampleReference({
							provider,
							kind: "site",
							id: "7",
							sourceKey: "site-seven",
							host: provider === "GITHUB" ? "github.com" : "gitlab.com",
						}),
					],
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
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/activity/facets", () =>
			HttpResponse.json({ teams: [], repositories: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/my-reviews", () => HttpResponse.json({ content: [] })),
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
		const { router } = renderRouteAtWithRouter("/product-feedback");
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
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/practices"));
		expect(router.state.location.searchStr).toBe(
			`?view=yours&detail=practice:${focusedChanges.slug}`,
		);
	});

	it("offers an admin the members page searched for the typed name", async () => {
		mockWorkspace({ role: "ADMIN" });
		server.use(http.get("*/workspaces/:workspaceSlug/practices", () => HttpResponse.json([])));
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/product-feedback");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "ada");
		const members = screen.getByRole("group", { name: "Members" });
		server.use(http.get("*/workspaces/acme/*", () => HttpResponse.json(null, { status: 503 })));
		await user.click(within(members).getByRole("option", { name: "Search members for “ada”" }));
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/admin/members"));
		expect(router.state.location.search).toMatchObject({ q: "ada" });
	});
});

function serveRepositoryLedger(kind: "GITHUB" | "GITLAB", label: string, mixed = false) {
	const listed = workspaceListItem("acme", { displayName: "Acme" });
	const workspace: Workspace = {
		...listed,
		kind,
		updatedAt: listed.createdAt,
		hasRoster: true,
		hasScmIdentity: true,
		ownActivitySources: [],
		publicActivityEnabled: false,
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		boardReviewsEnabled: false,
	};
	const entry: IntegrationCatalogEntry = {
		kind,
		displayName: label,
		reference: exampleReference({
			provider: kind,
			kind: "tool",
			id: "7",
			sourceKey: "site-seven",
			title: label,
		}),
		nextAction: "SYNC",
		managedAtProvider: false,
		credentialsStored: true,
		connectionId: 7,
		connectionState: "ACTIVE",
	};
	const resources = ["acme/api", "acme/web"].map((name, index): SyncResourceState => ({
		id: index + 1,
		reference: exampleReference({
			provider: kind,
			kind: "scm.repository",
			sourceKey: "site-seven",
			path: name,
			id: String(index + 1),
			title: name,
		}),
		externalId: name,
		type: "REPOSITORY",
		state: "SYNCED",
		freshness: "NEVER",
		counts: [],
	}));
	const repositories = resources.map(({ id, externalId, reference }) => ({
		id,
		key: externalId,
		reference,
	}));
	const catalog = [entry];
	if (mixed) {
		const otherSite = (sourceKey: string, connectionId: number): IntegrationCatalogEntry => ({
			...entry,
			connectionId,
			reference: exampleReference({
				provider: kind,
				sourceKey,
				kind: "tool",
				id: String(connectionId),
			}),
		});
		catalog.unshift(
			otherSite("site-nine", 9),
			otherSite("ambiguous", 10),
			otherSite("ambiguous", 11),
			{ ...otherSite("hidden", 12), reference: { availability: "UNAVAILABLE" } },
			{ ...otherSite("ended", 13), connectionState: "DISCONNECTED" },
		);
		for (const [sourceKey, key] of [
			["site-nine", "acme/api"],
			["missing", "acme/missing"],
			["ambiguous", "acme/ambiguous"],
			["hidden", "acme/hidden"],
			["ended", "acme/ended"],
		] as const) {
			const id = repositories.length + 1;
			repositories.push({
				id,
				key,
				reference: exampleReference({
					provider: kind,
					sourceKey,
					host: "other.acme.test",
					id: String(id),
					kind: "scm.repository",
					path: key,
				}),
			});
		}
		repositories.push({ id: 8, key: "acme/private", reference: { availability: "UNAVAILABLE" } });
	}
	server.use(
		http.get("*/workspaces/acme", () => HttpResponse.json(workspace)),
		http.get("*/workspaces/acme/activity/facets", () =>
			HttpResponse.json({ teams: [], repositories }),
		),
		http.get("*/workspaces/acme/practices", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/repositories", () =>
			HttpResponse.json(resources.map(({ externalId }) => externalId)),
		),
		http.get("*/workspaces/acme/connections/catalog", () => HttpResponse.json(catalog)),
		http.get("*/workspaces/acme/connections/7", () =>
			HttpResponse.json({
				id: 7,
				kind,
				family: "SCM",
				reference: toWire(entry.reference),
				state: "ACTIVE",
				createdAt: listed.createdAt.toISOString(),
				updatedAt: listed.createdAt.toISOString(),
				etag: '"1"',
			} satisfies Wire<ConnectionDetail>),
		),
		http.get("*/workspaces/acme/connections/7/sync", () =>
			HttpResponse.json({
				kind,
				connectionId: 7,
				connectionState: "ACTIVE",
				health: "HEALTHY",
				reference: entry.reference,
				resourceCounts: { total: 2, errored: 0, pending: 0, stale: 0 },
				backfillSupported: true,
				freshness: "NEVER",
			} satisfies ConnectionSyncStatus),
		),
		http.get("*/workspaces/acme/connections/7/sync/resources", () => HttpResponse.json(resources)),
		http.get("*/workspaces/acme/connections/7/sync/jobs", () =>
			HttpResponse.json({ content: [], totalPages: 0 }),
		),
		http.get("*/workspaces/acme/repositories/selection", () =>
			HttpResponse.json({ repositorySelection: "ALL" } satisfies GitLabRepositorySelection),
		),
		http.get("*/workspaces/acme/repositories/stopped", () => HttpResponse.json([])),
	);
}

describe("repositories by name", () => {
	it.each([
		["MEMBER", []],
		["ADMIN", ["catalog", "facets"]],
	] as const)(
		"matches repositories with active connections only for an open admin palette (%s)",
		async (role, expected) => {
			mockWorkspace({ role });
			const reads: string[] = [];
			server.use(
				http.get("*/workspaces/acme/practices", () => HttpResponse.json([])),
				http.get("*/workspaces/acme/activity/facets", () => {
					reads.push("facets");
					return HttpResponse.json({ teams: [], repositories: [] });
				}),
				http.get("*/workspaces/acme/connections/catalog", () => {
					reads.push("catalog");
					return HttpResponse.json([]);
				}),
				http.get("*/workspaces/acme/repositories", () => {
					reads.push("paths");
					return HttpResponse.json([]);
				}),
			);
			renderRouteAtWithRouter("/product-feedback");
			await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);
			expect(reads).toStrictEqual([]);
			await userEvent.setup().type(await openPalette(), "acme/");
			await screen.findByRole("option", { name: /Ask Hephaestus.*acme\//u });
			expect([...reads].sort()).toStrictEqual(expected);
		},
	);

	it("withdraws a previously readable path when Activity refuses a refresh", async () => {
		mockWorkspace({ role: "ADMIN" });
		serveRepositoryLedger("GITHUB", "GitHub");
		const { queryClient } = renderRouteAtWithRouter("/product-feedback");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);
		await userEvent.setup().type(await openPalette(), "acme/api");
		await screen.findByRole("option", { name: "acme/api" });
		server.use(
			http.get("*/workspaces/acme/activity/facets", () =>
				HttpResponse.json({ status: 403 }, { status: 403 }),
			),
		);
		const queryKey = getActivityFacetsQueryKey({ path: { workspaceSlug: "acme" } });
		await act(async () => {
			await queryClient.invalidateQueries({ queryKey });
		});
		await waitFor(() => expect(screen.queryByRole("option", { name: "acme/api" })).toBeNull());
		expect(queryClient.getQueryData(queryKey)).toBeUndefined();
	});

	it("keeps the selected connection for identical paths on two sites and omits missing, hidden, ended or ambiguous connections", async () => {
		mockWorkspace({ role: "ADMIN", provider: "GITLAB" });
		serveRepositoryLedger("GITLAB", "GitLab", true);
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([
					workspaceListItem("acme", {
						displayName: "Acme",
						sites: ["site-seven", "site-nine", "missing", "ambiguous", "hidden", "ended"].map(
							(sourceKey) =>
								exampleReference({ provider: "GITLAB", kind: "site", sourceKey, id: sourceKey }),
						),
					}),
				]),
			),
		);
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/product-feedback");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);
		await user.type(await openPalette(), "acme/");
		const group = await screen.findByRole("group", { name: "GitLab projects" });
		expect(screen.getAllByRole("option", { name: "acme/api" })).toHaveLength(2);
		expect(optionNames().filter((name) => name.startsWith("acme/"))).toStrictEqual([
			"acme/api",
			"acme/web",
			"acme/api",
		]);
		await user.click(within(group).getByRole("option", { name: "acme/api" }));
		await waitFor(() =>
			expect(router.state.location.search).toMatchObject({
				connectionId: 7,
				repository: "acme/api",
			}),
		);
		await screen.findByRole("heading", { name: "GitLab", level: 1 }, ROUTE_RENDER_WAIT);
	});

	it.each([
		["GitHub", "GITHUB", "Search repositories"],
		["GitLab", "GITLAB", "Search projects"],
	] as const)(
		"opens each %s repository with Enter and restores the filter on Back",
		async (label, kind, searchLabel) => {
			mockWorkspace({ role: "ADMIN", provider: kind });
			serveRepositoryLedger(kind, label);
			const user = userEvent.setup();
			const { router } = renderRouteAtWithRouter("/product-feedback");
			await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

			for (const [repository, other] of [
				["acme/api", "acme/web"],
				["acme/web", "acme/api"],
			] as const) {
				await user.type(await openPalette(), repository);
				await waitFor(() => expect(highlightedName()).toBe(repository));
				await user.keyboard("{Enter}");

				await waitFor(() =>
					expect(router.state.location.pathname).toBe("/w/acme/admin/integrations/scm"),
				);
				expect(router.state.location.search.connectionId).toBe(7);
				expect(new URLSearchParams(router.state.location.searchStr).get("repository")).toBe(
					repository,
				);
				await screen.findByRole("heading", { name: label, level: 1 }, ROUTE_RENDER_WAIT);
				const search = await screen.findByRole(
					"searchbox",
					{ name: searchLabel },
					ROUTE_RENDER_WAIT,
				);
				expect(search).toHaveProperty("value", repository);
				expect(
					screen.getByRole("cell", { name: (name: string) => name.includes(repository) }),
				).not.toBeNull();
				expect(
					screen.queryByRole("cell", { name: (name: string) => name.includes(other) }),
				).toBeNull();
			}

			await act(async () => router.history.back());
			await waitFor(() =>
				expect(router.state.location.search).toMatchObject({
					repository: "acme/api",
					connectionId: 7,
				}),
			);
			const search = screen.getByRole("searchbox", {
				name: searchLabel,
			});
			expect(search).toHaveProperty("value", "acme/api");
			expect(screen.getByRole("cell", { name: /acme\/api/u })).not.toBeNull();
			expect(screen.queryByRole("cell", { name: /acme\/web/u })).toBeNull();

			await user.clear(search);
			await waitFor(() => expect(router.state.location.searchStr).toBe("?connectionId=7"));
			expect(search).toHaveProperty("value", "");
			expect(screen.getByRole("cell", { name: /acme\/api/u })).not.toBeNull();
			expect(screen.getByRole("cell", { name: /acme\/web/u })).not.toBeNull();
		},
	);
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
		const { router } = renderRouteAtWithRouter("/product-feedback");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await openPalette();
		expect(screen.queryByRole("group", { name: "Recent" })).toBeNull();
		await user.type(screen.getByRole("combobox", { name: "Search pages and actions" }), "teams");
		server.use(
			http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json(null, { status: 503 })),
		);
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
		server.use(
			http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json(null, { status: 503 })),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/people");
		await screen.findByRole("link", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT);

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

	it("appends to the open panel, focuses the draft and keeps the page excluded", async () => {
		const conversation = mockWorkspace();
		server.use(
			http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json(null, { status: 503 })),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/people");
		await openConversationPanel(user);
		await user.type(
			await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT),
			"About my review:",
		);
		screen.getByText("From People");
		await user.click(
			screen.getByRole("button", { name: "Do not send this page with your message" }),
		);
		expect(screen.queryByText("From People")).toBeNull();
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
		expect(screen.queryByText("From People")).toBeNull();
		expect(conversation.submissions).toStrictEqual([]);
	});

	it("opens the conversation page with the draft where the panel does not show", async () => {
		const conversation = mockWorkspace();
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/product-feedback");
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
		renderRouteAtWithRouter("/product-feedback");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "quarterly bonus");
		await expect(screen.findByText("No results")).resolves.not.toBeNull();
		expect(screen.queryAllByRole("option")).toStrictEqual([]);
	});
});

/** The page under the palette is not under test; its own read fails. */
const TEAMS_UNAVAILABLE = http.get("*/workspaces/:workspaceSlug/teams", () =>
	HttpResponse.json(null, { status: 503 }),
);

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
		server.use(TEAMS_UNAVAILABLE);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/people");
		await screen.findByRole("link", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT);

		await user.type(await openPalette(), "quarterly bonus");

		await waitFor(() => expect(optionNames()).toStrictEqual(["Ask Hephaestus: “quarterly bonus”"]));
		expect(highlightedName()).toBe("Ask Hephaestus: “quarterly bonus”");
	});

	it("is on Ask Hephaestus for an admin, last, with the members search above it", async () => {
		mockWorkspace({ role: "ADMIN" });
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices", () => HttpResponse.json([])),
			TEAMS_UNAVAILABLE,
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/people");
		await screen.findByRole("link", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT);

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
			http.get("*/workspaces/:workspaceSlug/practices", () => HttpResponse.json([])),
			TEAMS_UNAVAILABLE,
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter("/w/acme/people");
		await screen.findByRole("link", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT);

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
	server.use(
		http.get("*/workspaces/:workspaceSlug/practices", () => HttpResponse.json([])),
		TEAMS_UNAVAILABLE,
	);
	return conversation;
}

describe("Enter on Ask Hephaestus when no page matches", () => {
	it.each(ROLES)(
		"puts the words into the composer's draft for %s, and sends nothing",
		async (_, role) => {
			const conversation = mockRole(role);
			const user = userEvent.setup();
			renderRouteAtWithRouter("/w/acme/people");
			await screen.findByRole("link", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT);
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

it("opens a matching personal review over the current workspace page", async () => {
	mockWorkspace({ practicesEnabled: true });
	const reviewId = "6c2a1585-8d81-46d4-b8f4-224736b680d7";
	const reference = exampleReference({
		provider: "GITHUB",
		kind: "scm.pull_request",
		id: "42",
		title: "Retry a timed out payment",
		path: "acme/api",
	});
	server.use(
		http.get("*/workspaces/acme/practices/reviewed", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/practice-groups/standings", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/my-reviews", () =>
			HttpResponse.json({
				content: [
					{
						reviewId,
						itemId: "42",
						createdAt: "2026-03-21T08:20:00Z",
						reference: toWire(reference),
						status: "COMPLETE",
					},
				],
			}),
		),
		http.get("*/workspaces/acme/teams", () => new HttpResponse(null, { status: 503 })),
		http.get("*/workspaces/acme/my-reviews/:id", () => new HttpResponse(null, { status: 404 })),
		http.get("*/workspaces/acme/practice-profile/*", () => new HttpResponse(null, { status: 404 })),
	);
	const user = userEvent.setup();
	const { router } = renderRouteAtWithRouter("/w/acme/people");
	await screen.findByRole("link", { name: /Ask Hephaestus/u }, ROUTE_RENDER_WAIT);
	await user.type(await openPalette(), "payment");
	const matches = await screen.findByRole("group", { name: "My reviews" }, ROUTE_RENDER_WAIT);
	await user.click(within(matches).getByRole("option", { name: /payment/iu }));
	await waitFor(() =>
		expect(router.state.location.maskedLocation?.pathname).toBe(`/w/acme/reviews/${reviewId}`),
	);
	expect(router.state.location.pathname).toBe("/w/acme/people");
});
