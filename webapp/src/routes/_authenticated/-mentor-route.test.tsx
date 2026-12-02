import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it } from "vitest";

import { server } from "@/mocks/server";
import { mockFeatureFlags } from "@/runtime/feature-flags/testing";
import { ConversationFake } from "@/test/conversation-server";
import { FakeEventSource } from "@/test/fake-event-source";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const UNKNOWN_REQUEST = "a9999999-0000-4000-8000-000000000999";

beforeAll(async () => loadRouteCode("/mentor"), ROUTE_RENDER_WAIT.timeout);

/** An account with no workspace and its own place. Any read marker write is recorded. */
function serve(fake: ConversationFake) {
	const readMarks: unknown[] = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/user/features", () => HttpResponse.json(mockFeatureFlags())),
		...fake.handlers(),
		http.put("*/conversation/read", async ({ request }) => {
			readMarks.push(await request.json());
			return HttpResponse.json({});
		}),
	);
	return { readMarks };
}

let fake: ConversationFake;
beforeEach(() => {
	fake = ConversationFake.personal();
});

it("asks in the person's own place, with no workspace", async () => {
	serve(fake);
	const user = userEvent.setup();
	renderRouteAt("/mentor");

	await user.type(
		await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT),
		"How do I write a clearer pull request description?",
	);
	await user.keyboard("{Enter}");

	await waitFor(() =>
		expect(fake.submissions.map(({ text }) => text)).toStrictEqual([
			"How do I write a clearer pull request description?",
		]),
	);
	expect(FakeEventSource.latest()?.url).toMatch(/\/user\/conversation\/events$/u);
	screen.getByText(/^Hephaestus is an AI system\. Its answers can be wrong/u);
});

it("offers no thread, no Share with support and no read marker in the person's own place", async () => {
	const turn = fake.addTurn({ status: "DONE" });
	fake.add({ kind: "USER", text: "What should I practice next?", turnId: turn.id });
	fake.add({ kind: "ANSWER", text: "Try one smaller pull request this week.", turnId: turn.id });
	const { readMarks } = serve(fake);
	renderRouteAt("/mentor");

	await screen.findByText("Try one smaller pull request this week.", {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("button", { name: /^Reply in thread/u })).toBeNull();
	expect(screen.queryByRole("button", { name: /^Share with support/u })).toBeNull();
	expect(readMarks).toStrictEqual([]);
});

it("brings the request that Open in app names into view", async () => {
	const turn = fake.addTurn({ status: "DONE" });
	fake.add({ kind: "USER", text: "Is my review comment too harsh?", turnId: turn.id });
	serve(fake);
	renderRouteAt(`/mentor?request=${turn.id}`);

	await screen.findByText("Is my review comment too harsh?", {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("We could not open this request")).toBeNull();
});

it.each([
	{ link: "an unknown request", request: UNKNOWN_REQUEST },
	{ link: "a malformed link", request: "not-a-request" },
])("shows the one unavailable view for $link", async ({ request }) => {
	fake.add({ kind: "USER", text: "A question that must not show" });
	serve(fake);
	renderRouteAt(`/mentor?request=${request}`);

	await screen.findByText("We could not open this request", {}, ROUTE_RENDER_WAIT);
	screen.getByText("The link may be wrong, or the request is not yours.");
	expect(screen.queryByText("A question that must not show")).toBeNull();
	expect(screen.getByRole("link", { name: "Open your conversation" }).getAttribute("href")).toBe(
		"/mentor",
	);
});
