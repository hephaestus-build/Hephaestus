import { createBrowserHistory } from "@tanstack/react-router";
import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { afterEach, assert, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import { identityProviders } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ConversationFake } from "@/test/conversation-server";
import { captureNavigation, restoreNavigation } from "@/test/navigation";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const PAGE = "/about?source=standalone#top";

beforeAll(
	async () => loadRouteCode("/about", "/privacy", "/settings", "/settings/account", "/w/acme"),
	ROUTE_RENDER_WAIT.timeout,
);

beforeEach(() => {
	const acme = workspaceListItem("acme");
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([acme])),
		http.get("*/workspaces/acme", () => HttpResponse.json(acme)),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/legal-overrides/:page", () => HttpResponse.text("Legal information.")),
	);
});

let history: ReturnType<typeof createBrowserHistory> | undefined;

/** The browser's own history, because the address that it shows is not the one the router matches. */
function openPage(path: string) {
	window.history.pushState(null, "", path);
	history = createBrowserHistory();
	return renderRouteAtWithRouter(history).router;
}

afterEach(() => {
	history?.destroy();
	history = undefined;
	window.history.replaceState(null, "", "/");
	vi.unstubAllGlobals();
});

const shownAddress = () =>
	`${window.location.pathname}${window.location.search}${window.location.hash}`;

const dialog = async () =>
	within(await screen.findByRole("dialog", { name: "Settings" }, ROUTE_RENDER_WAIT));

const section = async (name: string) => screen.findByRole("region", { name }, ROUTE_RENDER_WAIT);

async function expectClosed() {
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull(), ROUTE_RENDER_WAIT);
}

const accountButton = async () =>
	screen.findByRole("button", { name: /^The Octocat/u }, ROUTE_RENDER_WAIT);

async function openFromTheMenu() {
	const user = userEvent.setup();
	await user.click(await accountButton());
	await user.click(await screen.findByRole("menuitem", { name: /^Settings/u }));
	return { user, settings: await dialog() };
}

describe("the settings over a page", () => {
	it("opens over the page, gives each section its address, and closes to the same page and control", async () => {
		const router = openPage(PAGE);
		const { user, settings } = await openFromTheMenu();
		expect(router.state.location.pathname).toBe("/about");
		expect(screen.getByText("Who makes Hephaestus")).not.toBeNull();
		await waitFor(() => expect(shownAddress()).toBe("/settings"));
		const { length } = window.history;

		await user.click(settings.getByRole("link", { name: "Privacy" }));
		await section("Privacy");
		expect(shownAddress()).toBe("/settings/privacy");
		await user.click(settings.getByRole("link", { name: "General" }));
		await section("General");
		expect(shownAddress()).toBe("/settings/general");
		expect(window.history).toHaveLength(length);

		await user.click(settings.getByRole("button", { name: "Close" }));
		await expectClosed();
		await waitFor(() => expect(shownAddress()).toBe(PAGE));
		await waitFor(async () => expect(document.activeElement).toBe(await accountButton()));
	});

	it("leaves the page where the reader scrolled it to", async () => {
		const scrollTo = vi.spyOn(window, "scrollTo");
		openPage("/about");
		await accountButton();
		vi.stubGlobal("scrollY", 640);
		fireEvent.scroll(document);
		const { user, settings } = await openFromTheMenu();
		scrollTo.mockClear();
		await user.click(settings.getByRole("link", { name: "AI" }));
		await section("AI");
		await user.click(settings.getByRole("button", { name: "Close" }));
		await expectClosed();
		await waitFor(() => expect(shownAddress()).toBe("/about"));
		await waitFor(() =>
			expect(scrollTo).toHaveBeenCalledWith(
				expect.objectContaining({ top: 640, behavior: "instant" }),
			),
		);
		expect(scrollTo).toHaveBeenCalledOnce();
		scrollTo.mockRestore();
	});

	it("leaves the settings with Back, and opens the last section again with Forward", async () => {
		openPage(PAGE);
		const { user, settings } = await openFromTheMenu();
		await user.click(settings.getByRole("link", { name: "Security" }));
		await section("Security");

		act(() => window.history.back());
		await expectClosed();
		expect(shownAddress()).toBe(PAGE);

		act(() => window.history.forward());
		await section("Security");
		expect(shownAddress()).toBe("/settings/security");
	});

	it("keeps the page and the section on a reload", async () => {
		openPage(PAGE);
		const { user, settings } = await openFromTheMenu();
		await user.click(settings.getByRole("link", { name: "Security" }));
		await section("Security");

		// A reload starts the app again on the same history entry.
		cleanup();
		history?.destroy();
		history = createBrowserHistory();
		const { router } = renderRouteAtWithRouter(history);
		const again = await dialog();
		await section("Security");
		await waitFor(() => expect(shownAddress()).toBe("/settings/security"));
		expect(router.state.location.pathname).toBe("/about");
		await user.click(again.getByRole("button", { name: "Close" }));
		await expectClosed();
		await waitFor(() => expect(shownAddress()).toBe(PAGE));
	});

	it("comes back from an outside sign-in to the section over the same page", async () => {
		server.use(
			http.get("*/identity-providers", () =>
				HttpResponse.json([
					...identityProviders,
					{
						registrationId: "slack",
						displayName: "Slack",
						providerType: "SLACK",
						use: "LINK_ONLY",
					},
				]),
			),
		);
		openPage(PAGE);
		const { user, settings } = await openFromTheMenu();
		const assigned = captureNavigation();
		await user.click(await settings.findByRole("button", { name: "Connect Slack" }));
		await waitFor(() => expect(assigned).toHaveLength(1));
		const [signIn] = assigned;
		assert(signIn !== undefined);
		const returnTo = new URL(signIn).searchParams.get("returnTo");
		assert(returnTo !== null);
		restoreNavigation();

		cleanup();
		history?.destroy();
		openPage(returnTo);
		const back = await dialog();
		await section("Account");
		await waitFor(() => expect(shownAddress()).toMatch(/^\/settings/u));
		await user.click(back.getByRole("button", { name: "Close" }));
		await expectClosed();
		await waitFor(() => expect(shownAddress()).toBe("/about?source=standalone"));
	});

	it("shows a setting of the open section each time that the reader asks for it", async () => {
		const scrolled = vi.spyOn(Element.prototype, "scrollIntoView").mockImplementation(() => {
			// The page has no layout here.
		});
		openPage(PAGE);
		const { user, settings } = await openFromTheMenu();
		await settings.findByRole("button", { name: "Delete account" });
		scrolled.mockClear();

		const search = settings.getByRole("combobox", { name: "Search settings" });
		await user.type(search, "delete");
		await user.click(settings.getByRole("option", { name: /^Delete account/u }));
		await waitFor(() => expect(scrolled).toHaveBeenCalledOnce());
		await user.type(search, "delete");
		await user.click(settings.getByRole("option", { name: /^Delete account/u }));
		await waitFor(() => expect(scrolled).toHaveBeenCalledTimes(2));
		scrolled.mockRestore();
	});

	it("starts with an empty search the next time", async () => {
		openPage(PAGE);
		const { user, settings } = await openFromTheMenu();
		await user.type(settings.getByRole("combobox", { name: "Search settings" }), "delete");
		await user.click(settings.getByRole("button", { name: "Close" }));
		await expectClosed();

		const again = await openFromTheMenu();
		again.settings.getByRole("link", { name: "Security" });
	});

	it("goes on without the page when the reader leaves its workspace", async () => {
		let listed = [workspaceListItem("acme"), workspaceListItem("tutors")];
		vi.stubGlobal("ResizeObserver", ObserverStub);
		server.use(
			http.get("*/workspaces", () => HttpResponse.json(listed)),
			// The page below is the conversation of the workspace.
			...new ConversationFake().handlers(),
			http.get("*/workspaces/tutors/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
			http.delete("*/workspaces/acme/members/me", () => {
				listed = listed.filter(({ workspaceSlug }) => workspaceSlug !== "acme");
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const router = openPage("/w/acme?settings=account");
		const settings = await dialog();
		const user = userEvent.setup();
		await user.click(await settings.findByRole("button", { name: /^Leave acme/iu }));
		const confirmation = within(await screen.findByRole("alertdialog"));
		await user.click(confirmation.getByRole("button", { name: "Leave workspace" }));

		await waitFor(() => expect(shownAddress()).toBe("/settings/account#workspaces"));
		const list = await dialog();
		await user.click(list.getByRole("link", { name: "Privacy" }));
		await section("Privacy");
		expect(router.state.location.pathname).toBe("/settings/privacy");
	});

	it("closes only the top layer with Escape", async () => {
		openPage(PAGE);
		const { user, settings } = await openFromTheMenu();
		await user.click(await settings.findByRole("button", { name: "Delete account" }));
		await screen.findByRole("alertdialog");
		await user.keyboard("{Escape}");
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		expect(shownAddress()).toMatch(/^\/settings/u);
		await user.keyboard("{Escape}");
		await expectClosed();
		await waitFor(() => expect(shownAddress()).toBe(PAGE));
	});
});

describe("the settings on their own", () => {
	it.each([
		["/settings", "Account", "/settings"],
		["/settings/notifications", "Notifications", "/settings/notifications"],
		// Sign-in and posted comments link directly to settings by fragment.
		["/settings#passkeys", "Security", "/settings/security#passkeys"],
		["/settings#practice-feedback", "AI", "/settings/ai#practice-feedback"],
		["/settings#preferences", "Account", "/settings#preferences"],
		["/settings/passkeys", "Account", "/settings"],
	])("%s opens %s", async (path, name, address) => {
		openPage(path);
		await section(name);
		await waitFor(() => expect(shownAddress()).toBe(address));
	});

	it("opens one dialog when the address asks for the settings twice", async () => {
		openPage("/settings/security?settings=privacy");
		await section("Security");
		expect(screen.getAllByRole("dialog")).toHaveLength(1);
	});

	it("opens over the member's page from a link to the start page", async () => {
		// The page below is the conversation of the workspace.
		vi.stubGlobal("ResizeObserver", ObserverStub);
		server.use(...new ConversationFake().handlers());
		const router = openPage("/?settings=privacy");
		await section("Privacy");
		expect(router.state.location.pathname).toBe("/w/acme/conversation");
	});

	it("closes to Work for a member, because the workspace address would record a read", async () => {
		vi.stubGlobal("ResizeObserver", ObserverStub);
		server.use(...new ConversationFake().handlers());
		const user = userEvent.setup();
		const router = openPage("/settings/general");
		const settings = await dialog();
		await user.click(settings.getByRole("button", { name: "Close" }));
		await expectClosed();
		expect(router.state.location.pathname).toBe("/w/acme/work");
		expect(router.state.location.search).toStrictEqual({ view: "yours" });
	});

	it("closes to the start page, because no page is open below", async () => {
		server.use(http.get("*/workspaces", () => HttpResponse.json([])));
		const user = userEvent.setup();
		const router = openPage("/settings/general");
		const settings = await dialog();
		await user.click(settings.getByRole("button", { name: "Close" }));
		await expectClosed();
		expect(router.state.location.pathname).toBe("/");
	});
});

describe("the settings on a phone", () => {
	beforeEach(() => {
		vi.stubGlobal("innerWidth", 390);
		vi.stubGlobal("ResizeObserver", ObserverStub);
		vi.stubGlobal("matchMedia", (query: string) => ({
			matches: query.includes("max-width"),
			media: query,
			addEventListener: vi.fn(),
			removeEventListener: vi.fn(),
		}));
	});

	it("shows the list, then a section, and Back goes the same way", async () => {
		const user = userEvent.setup();
		openPage("/about");
		await user.click(
			await screen.findByRole("button", { name: "Toggle sidebar" }, ROUTE_RENDER_WAIT),
		);
		const { settings: list } = await openFromTheMenu();
		expect(screen.queryByRole("region", { name: "Account" })).toBeNull();
		await user.click(list.getByRole("link", { name: "Privacy" }));
		await section("Privacy");
		expect(shownAddress()).toBe("/settings/privacy");

		act(() => window.history.back());
		await waitFor(
			() => expect(screen.queryByRole("region", { name: "Privacy" })).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		await screen.findByRole("link", { name: "Security" }, ROUTE_RENDER_WAIT);

		await user.click(screen.getByRole("link", { name: "Security" }));
		await section("Security");
		await user.click(screen.getByRole("button", { name: "All settings" }));
		await screen.findByRole("link", { name: "Security" });
	});

	it("closes from a section when a link opened the settings over the page", async () => {
		const user = userEvent.setup();
		openPage("/about?settings=account");
		await section("Account");
		await user.click(screen.getByRole("button", { name: "All settings" }));
		const list = await dialog();
		await user.click(list.getByRole("link", { name: "Privacy" }));
		await section("Privacy");
		await user.click(screen.getByRole("button", { name: "Close" }));
		await expectClosed();
		await waitFor(() => expect(shownAddress()).toBe("/about"));
	});
});
