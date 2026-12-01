import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(async () => {
	await loadRouteCode("/settings", "/w/acme/workspace-activity", "/w/acme/teams");
	await import("@/routes/-ProductFeedbackComposer");
	await import("@/routes/-KeyboardShortcutsContainer");
}, ROUTE_RENDER_WAIT.timeout);

/** Cmd or Ctrl and K opens the palette on any page; a command goes through the router. */
describe("command palette", () => {
	beforeEach(() => {
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { displayName: "Acme" })]),
			),
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("MEMBER")),
			),
			// The destination's own data is not under test here.
			http.get("*/workspaces/:workspaceSlug/activity/people", () =>
				HttpResponse.json(null, { status: 503 }),
			),
		);
	});

	it("opens on Ctrl+K, offers a member no administration, and goes to the chosen page", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		let taken = false;
		await act(async () => {
			taken = !fireEvent.keyDown(document.body, { key: "k", code: "KeyK", ctrlKey: true });
		});
		expect(taken).toBe(true);
		const field = await screen.findByRole(
			"combobox",
			{ name: "Search pages and actions" },
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("option", { name: "Members" })).toBeNull();

		await user.type(field, "workspace activity");
		await user.keyboard("{Enter}");

		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/workspace-activity"));
		expect(screen.queryByRole("dialog", { name: "Search pages and actions" })).toBeNull();
	});

	it("opens from the search button in the header", async () => {
		const user = userEvent.setup();
		renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await user.click(
			await screen.findByRole("button", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT),
		);

		await expect(
			screen.findByRole("dialog", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT),
		).resolves.not.toBeNull();
	});

	it("stays open when a second press arrives while its code loads", async () => {
		renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		act(() => {
			fireEvent.keyDown(document.body, { key: "k", code: "KeyK", ctrlKey: true });
			fireEvent.keyDown(document.body, { key: "k", code: "KeyK", ctrlKey: true });
		});

		await expect(
			screen.findByRole("dialog", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT),
		).resolves.not.toBeNull();
	});

	it("keeps focus in the feedback composer that it opened", async () => {
		const user = userEvent.setup();
		renderRouteAtWithRouter("/settings");
		await user.click(
			await screen.findByRole("button", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT),
		);
		await user.type(
			await screen.findByRole("combobox", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT),
			"send feedback",
		);
		await user.keyboard("{Enter}");

		const message = await screen.findByRole(
			"textbox",
			{ name: "Your feedback" },
			ROUTE_RENDER_WAIT,
		);
		await waitFor(() => expect(document.activeElement).toBe(message));
		expect(screen.queryByRole("dialog", { name: "Search pages and actions" })).toBeNull();
	});

	it("opens the keyboard shortcuts from its list of actions", async () => {
		const user = userEvent.setup();
		renderRouteAtWithRouter("/settings");
		await user.click(
			await screen.findByRole("button", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT),
		);
		await user.type(
			await screen.findByRole("combobox", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT),
			"keyboard shortcuts",
		);
		await user.keyboard("{Enter}");

		await expect(
			screen.findByRole("dialog", { name: "Keyboard shortcuts" }, ROUTE_RENDER_WAIT),
		).resolves.not.toBeNull();
	});
});

/** `?` and G then a letter work on any page, but never while a field takes the keys. */
describe("keyboard shortcuts without a modifier", () => {
	beforeEach(() => {
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { displayName: "Acme" })]),
			),
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("MEMBER")),
			),
			// The destination's own data is not under test here.
			http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json(null, { status: 503 })),
			...new ConversationFake("acme").handlers(),
		);
	});

	it("lists every shortcut on ?, and returns focus when Escape closes the list", async () => {
		const user = userEvent.setup();
		renderRouteAtWithRouter("/settings");
		const account = await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);
		account.focus();

		// The listener arrives with its own chunk, after the page.
		await waitFor(async () => {
			await user.keyboard("?");
			expect(screen.getByRole("dialog", { name: "Keyboard shortcuts" })).not.toBeNull();
		}, ROUTE_RENDER_WAIT);
		const sheet = screen.getByRole("dialog", { name: "Keyboard shortcuts" });
		expect(within(sheet).getByRole("region", { name: "You" })).not.toBeNull();
		expect(within(sheet).getByText("Teams")).not.toBeNull();
		expect(within(sheet).queryByText("Members")).toBeNull();

		await user.keyboard("{Escape}");
		await waitFor(() =>
			expect(screen.queryByRole("dialog", { name: "Keyboard shortcuts" })).toBeNull(),
		);
		expect(document.activeElement).toBe(account);
	});

	it("goes to a page on G then its letter", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		await waitFor(async () => {
			await user.keyboard("gt");
			expect(router.state.location.pathname).toBe("/w/acme/teams");
		}, ROUTE_RENDER_WAIT);
	});

	it("leaves the letters to a text field", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		act(() => {
			fireEvent.keyDown(document.body, { key: "k", code: "KeyK", ctrlKey: true });
		});
		const field = await screen.findByRole(
			"combobox",
			{ name: "Search pages and actions" },
			ROUTE_RENDER_WAIT,
		);
		await user.type(field, "gt?");

		expect(field).toHaveProperty("value", "gt?");
		expect(router.state.location.pathname).toBe("/settings");
		expect(screen.queryByRole("dialog", { name: "Keyboard shortcuts" })).toBeNull();

		// The same keys on the page do go. The first Escape clears the search, the second closes.
		await user.keyboard("{Escape}");
		expect(field).toHaveProperty("value", "");
		await user.keyboard("{Escape}");
		await waitFor(() =>
			expect(screen.queryByRole("dialog", { name: "Search pages and actions" })).toBeNull(),
		);
		await user.keyboard("gt");
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/teams"));
	});
});
