import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it } from "vitest";

import { server } from "@/mocks/server";
import { mockFeatureFlags } from "@/runtime/feature-flags/testing";
import { ConversationFake, scopeEpochHeader } from "@/test/conversation-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

/**
 * The account menu, the search and a question asked with no workspace offer the person's own place
 * only where the server takes a question there, or the person has a conversation there to read and
 * delete. `/ask` stays reachable by link either way.
 */

beforeAll(async () => {
	await loadRouteCode("/settings", "/ask");
	await import("@/routes/-CommandPaletteContainer");
}, ROUTE_RENDER_WAIT.timeout);

const OWN_CONVERSATION = "c1000000-0000-4000-8000-000000000001";
const QUESTION = "how do I review a big pull request?";

/** An account with no workspace, whose own conversation reads as `conversation`, or fails. */
function serve(conversation: object | "failing") {
	let reads = 0;
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/user/features", () => HttpResponse.json(mockFeatureFlags())),
		http.get("*/user/conversation", () => {
			reads += 1;
			return conversation === "failing"
				? HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 })
				: HttpResponse.json(
						{
							canDeleteConversation: true,
							latestSeq: 0,
							scopeEpoch: 0,
							activeTurns: [],
							threads: [],
							...conversation,
						},
						{ headers: scopeEpochHeader(0) },
					);
		}),
		// The rest of the person's own place: its entries, turns and writes.
		...ConversationFake.personal().handlers(),
	);
	return { reads: () => reads };
}

async function menuOffersAsk(user: ReturnType<typeof userEvent.setup>) {
	await user.click(await screen.findByRole("button", { name: /^Account,/u }, ROUTE_RENDER_WAIT));
	const menu = await screen.findByRole("menu");
	const offered = within(menu).queryByRole("menuitem", { name: "Ask Hephaestus" }) !== null;
	await user.keyboard("{Escape}");
	await waitFor(() => expect(screen.queryByRole("menu")).toBeNull());
	return offered;
}

async function openPalette() {
	act(() => {
		fireEvent.keyDown(document.body, { key: "k", code: "KeyK", ctrlKey: true });
	});
	return screen.findByRole("combobox", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT);
}

function optionNames() {
	return screen
		.queryAllByRole("option")
		.map(
			(option) =>
				option.querySelector("[data-slot=command-item-text]")?.textContent ?? option.textContent,
		);
}

/** Renders a signed-in page once the account's own conversation has been read. */
async function renderSettled(read: () => number) {
	const user = userEvent.setup();
	const rendered = renderRouteAtWithRouter("/settings");
	await screen.findByRole("heading", { name: "User settings" }, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(read()).toBeGreaterThan(0));
	return { user, ...rendered };
}

it("offers Ask Hephaestus everywhere, and a question goes to /ask, where the server takes one", async () => {
	const { reads } = serve({ canAsk: true });
	const { user, router } = await renderSettled(reads);

	await waitFor(async () => expect(menuOffersAsk(user)).resolves.toBe(true));
	const field = await openPalette();
	expect(optionNames()).toContain("Ask Hephaestus");
	await user.type(field, QUESTION);
	await user.click(await screen.findByRole("option", { name: `Ask Hephaestus: “${QUESTION}”` }));

	await waitFor(() => expect(router.state.location.pathname).toBe("/ask"));
	const composer = await screen.findByRole(
		"textbox",
		{ name: "Message Hephaestus" },
		ROUTE_RENDER_WAIT,
	);
	expect(composer).toHaveProperty("value", QUESTION);
});

it("offers the page but no question where the person has a conversation and the server takes no question", async () => {
	const { reads } = serve({ id: OWN_CONVERSATION, canAsk: false });
	const { user } = await renderSettled(reads);

	await waitFor(async () => expect(menuOffersAsk(user)).resolves.toBe(true));
	const field = await openPalette();
	expect(optionNames()).toContain("Ask Hephaestus");
	await user.type(field, QUESTION);
	await waitFor(() => expect(optionNames()).toStrictEqual([]));
});

it.each([
	{
		state: "with no conversation while the server takes no question",
		conversation: { canAsk: false },
	},
	{
		state: "while the read of the person's own conversation fails",
		conversation: "failing" as const,
	},
])("offers no Ask Hephaestus $state, and /ask still opens by link", async ({ conversation }) => {
	const { reads } = serve(conversation);
	const { user, router } = await renderSettled(reads);

	await expect(menuOffersAsk(user)).resolves.toBe(false);
	const field = await openPalette();
	expect(optionNames()).not.toContain("Ask Hephaestus");
	await user.type(field, QUESTION);
	await waitFor(() => expect(optionNames()).toStrictEqual([]));
	await user.keyboard("{Escape}");

	await router.navigate({ to: "/ask" });
	await screen.findByRole("heading", { level: 1, name: "Ask Hephaestus" }, ROUTE_RENDER_WAIT);
});
