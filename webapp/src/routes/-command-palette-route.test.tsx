import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { setCharacterKeyShortcutsOn } from "@/lib/character-key-shortcuts";

import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { nextFrame } from "@/test/async";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(async () => {
	await loadRouteCode("/settings", "/w/acme/work?view=workspace", "/w/acme/people");
	await import("@/routes/-ProductFeedbackComposer");
	await import("@/routes/-KeyboardShortcutsContainer");
}, ROUTE_RENDER_WAIT.timeout);

// The choice lives in this browser's storage, so no test inherits another's.
beforeEach(() => setCharacterKeyShortcutsOn(true));

/** Cmd or Ctrl and K opens the palette on any page; a command goes through the router. */
describe("command palette", () => {
	beforeEach(() => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/team-projects/mine", () => HttpResponse.json([])),
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { displayName: "Acme" })]),
			),
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("MEMBER")),
			),
			// Teams reads the workspace to know whether to list the reader's team projects.
			http.get("*/workspaces/:workspaceSlug", ({ params }) =>
				HttpResponse.json(workspaceListItem(String(params.workspaceSlug))),
			),
			// The destination's own data is not under test here.
			http.get("*/workspaces/:workspaceSlug/activity/*", () =>
				HttpResponse.json(null, { status: 503 }),
			),
			...new ConversationFake("acme").handlers(),
		);
	});

	it("waits for a confirmation to close, then opens on Ctrl+K, offers a member no administration, and goes to the chosen page", async () => {
		const user = userEvent.setup();
		// Its code is here before the press, so an opened palette would show at once.
		await import("@/routes/-CommandPaletteContainer");
		const { router } = renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);

		// The rule reads the page: a modal dialog in the center holds both shortcuts, and takes the
		// keys, so that the browser's own binding does not move focus out of it.
		const confirmation = document.createElement("div");
		confirmation.setAttribute("role", "dialog");
		confirmation.setAttribute("aria-modal", "true");
		document.body.append(confirmation);
		let left: boolean[] = [];
		await act(async () => {
			left = [
				fireEvent.keyDown(document.body, { key: "k", code: "KeyK", ctrlKey: true }),
				fireEvent.keyDown(document.body, {
					key: "F",
					code: "KeyF",
					ctrlKey: true,
					shiftKey: true,
				}),
			];
			await nextFrame();
		});
		expect(left).toStrictEqual([false, false]);
		expect(screen.queryByRole("combobox", { name: "Search pages and actions" })).toBeNull();
		expect(screen.queryByRole("dialog", { name: /^Send feedback/u })).toBeNull();
		confirmation.remove();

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

		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/work"));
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
			http.get("*/workspaces/:workspaceSlug/team-projects/mine", () => HttpResponse.json([])),
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { displayName: "Acme" })]),
			),
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("MEMBER")),
			),
			// Teams reads the workspace to know whether to list the reader's team projects.
			http.get("*/workspaces/:workspaceSlug", ({ params }) =>
				HttpResponse.json(workspaceListItem(String(params.workspaceSlug))),
			),
			// The destination's own data is not under test here.
			http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json(null, { status: 503 })),
			http.get("*/workspaces/:workspaceSlug/people", () =>
				HttpResponse.json({ content: [], totalPages: 0 }),
			),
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
		expect(within(sheet).getByRole("region", { name: "Navigation" })).not.toBeNull();
		expect(within(sheet).getByText("People")).not.toBeNull();
		expect(within(sheet).queryByText("People: Members")).toBeNull();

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
			expect(router.state.location.pathname).toBe("/w/acme/people");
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
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/people"));
	});
});

/** The person can turn `?` and G then a letter off (WCAG 2.2 SC 2.1.4); Ctrl+K still opens Search. */
describe("character key shortcuts turned off", () => {
	beforeEach(() => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/team-projects/mine", () => HttpResponse.json([])),
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { displayName: "Acme" })]),
			),
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("MEMBER")),
			),
			// Teams reads the workspace to know whether to list the reader's team projects.
			http.get("*/workspaces/:workspaceSlug", ({ params }) =>
				HttpResponse.json(workspaceListItem(String(params.workspaceSlug))),
			),
			// The destination's own data is not under test here.
			http.get("*/workspaces/:workspaceSlug/activity/*", () =>
				HttpResponse.json(null, { status: 503 }),
			),
			...new ConversationFake("acme").handlers(),
		);
	});

	const sheetName = { name: "Keyboard shortcuts" };
	const searchName = { name: "Search pages and actions" };

	async function openSheetFromSearch(user: ReturnType<typeof userEvent.setup>) {
		await user.click(await screen.findByRole("button", searchName, ROUTE_RENDER_WAIT));
		await user.type(
			await screen.findByRole("combobox", searchName, ROUTE_RENDER_WAIT),
			"keyboard shortcuts",
		);
		await user.keyboard("{Enter}");
		return screen.findByRole("dialog", sheetName, ROUTE_RENDER_WAIT);
	}

	/** Search opens on Ctrl+K from the focused control. A navigation by G then A would have started by then. */
	async function openSearchWithCtrlK() {
		act(() => {
			fireEvent.keyDown(document.activeElement ?? document.body, {
				key: "k",
				code: "KeyK",
				ctrlKey: true,
			});
		});
		return screen.findByRole("combobox", searchName, ROUTE_RENDER_WAIT);
	}

	async function closeSheet(user: ReturnType<typeof userEvent.setup>) {
		await user.keyboard("{Escape}");
		await waitFor(() => expect(screen.queryByRole("dialog", sheetName)).toBeNull());
	}

	it("stops ? and G then A from the page, keeps Ctrl+K, and starts both again when turned back on", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/settings");
		const account = await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);
		account.focus();

		// The listener arrives with its own chunk, after the page.
		await waitFor(async () => {
			await user.keyboard("?");
			expect(screen.getByRole("dialog", sheetName)).not.toBeNull();
		}, ROUTE_RENDER_WAIT);
		const toggle = screen.getByRole("switch", { name: "Character key shortcuts" });
		expect(toggle.getAttribute("aria-checked")).toBe("true");
		await user.click(toggle);
		expect(toggle.getAttribute("aria-checked")).toBe("false");
		await closeSheet(user);

		account.focus();
		await user.keyboard("?");
		expect(screen.queryByRole("dialog", sheetName)).toBeNull();
		await user.keyboard("ga");
		const search = await openSearchWithCtrlK();
		expect(router.state.location.pathname).toBe("/settings");
		// Search names no shortcut that is off, to the eye or to a screen reader.
		await user.type(search, "keyboard shortcuts");
		const row = await screen.findByRole("option", sheetName, ROUTE_RENDER_WAIT);
		expect(row.getAttribute("aria-keyshortcuts")).toBeNull();
		expect(row.textContent).toBe("Keyboard shortcuts");
		await user.keyboard("{Escape}{Escape}");
		await waitFor(() => expect(screen.queryByRole("dialog", searchName)).toBeNull());

		// Search still reaches the sheet, which says the shortcuts are off and turns them back on.
		const sheet = await openSheetFromSearch(user);
		expect(within(sheet).getByRole("region", { name: "Navigation shortcuts off" })).not.toBeNull();
		await user.click(within(sheet).getByRole("switch", { name: "Character key shortcuts" }));
		await closeSheet(user);

		account.focus();
		await user.keyboard("?");
		await screen.findByRole("dialog", sheetName, ROUTE_RENDER_WAIT);
		await closeSheet(user);
		await user.keyboard("ga");
		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/work"));
	});

	it("stays off after a reload", async () => {
		const user = userEvent.setup();
		renderRouteAtWithRouter("/settings");
		await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);
		await user.click(
			within(await openSheetFromSearch(user)).getByRole("switch", {
				name: "Character key shortcuts",
			}),
		);
		cleanup();
		// The second render reads the choice back from storage, as a reload does.
		expect(window.localStorage.getItem("hephaestus:character-key-shortcuts")).toBe("off");

		const { router } = renderRouteAtWithRouter("/settings");
		const account = await screen.findByRole("button", { name: /Acme/u }, ROUTE_RENDER_WAIT);
		// The sheet and the listener mount together, so once the sheet opens the listener is there.
		const sheet = await openSheetFromSearch(user);
		expect(
			within(sheet)
				.getByRole("switch", { name: "Character key shortcuts" })
				.getAttribute("aria-checked"),
		).toBe("false");
		await closeSheet(user);

		account.focus();
		await user.keyboard("?ga");
		expect(screen.queryByRole("dialog", sheetName)).toBeNull();
		await openSearchWithCtrlK();
		expect(router.state.location.pathname).toBe("/settings");
	});
});
