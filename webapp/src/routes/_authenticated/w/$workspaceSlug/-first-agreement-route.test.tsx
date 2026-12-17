import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse, type PathParams } from "msw";
import { afterEach, assert, beforeAll, expect, it } from "vitest";

import type { AnswerFirstAgreementRequest, CheckIn } from "@/api/types.gen";
import { browserTimeZone, type Wire } from "@/lib/dates";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { mockFeatureFlags } from "@/runtime/feature-flags/testing";
import { ConversationFake } from "@/test/conversation-server";
import { precedes } from "@/test/dom";
import { FakeEventSource } from "@/test/fake-event-source";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const CARD = { name: "What Hephaestus can do next" };

beforeAll(async () => {
	await loadRouteCode("/w/acme/conversation");
}, ROUTE_RENDER_WAIT.timeout);

afterEach(() => {
	server.events.removeAllListeners();
});

function checkIn(fields: Partial<Wire<CheckIn>> = {}): Wire<CheckIn> {
	return {
		id: "c1000000-0000-4000-8000-000000000001",
		state: "ACTIVE",
		aboutGoal: false,
		weekday: "FRIDAY",
		localTime: "16:00",
		timeZone: browserTimeZone(),
		nextOccurrenceAt: "2026-12-04T15:00:00Z",
		revision: 0,
		...fields,
	};
}

/**
 * A member whose Hephaestus can answer, with the account's first agreement and check-ins. Each write
 * lands in `writes`. As the server does, one answer writes the reflection and the answer together, and
 * adds no reflection beside a running one.
 */
function serve(
	fake: ConversationFake,
	{ answeredAt, checkIns = [] }: { answeredAt?: string; checkIns?: Wire<CheckIn>[] } = {},
) {
	const writes: { request: string; body?: unknown }[] = [];
	const reads: string[] = [];
	let answered = answeredAt;
	let held = checkIns;
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem(fake.workspaceSlug)])),
		http.get("*/user/features", () => HttpResponse.json(mockFeatureFlags())),
		http.get("*/workspaces/:workspaceSlug/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/:workspaceSlug/onboarding/me", () =>
			HttpResponse.json({
				...workspaceOnboarding(),
				aiChoice: "IN_HOUSE_ONLY",
				aiOptions: [
					{
						choice: "IN_HOUSE_ONLY",
						conversationReady: true,
						practiceReviewsReady: true,
						models: [],
					},
				],
			}),
		),
		http.get("*/user/first-agreement", () => {
			reads.push("first-agreement");
			return HttpResponse.json(answered === undefined ? {} : { answeredAt: answered });
		}),
		http.put<PathParams, AnswerFirstAgreementRequest>(
			"*/user/first-agreement",
			async ({ request }) => {
				const body = await request.json();
				writes.push({ request: "answer", body });
				answered = "2026-12-03T10:00:00Z";
				if (body.weeklyReflection === undefined) {
					return HttpResponse.json({ answeredAt: answered });
				}
				const running = held.find(
					({ aboutGoal, state }) => !aboutGoal && (state === "ACTIVE" || state === "PAUSED"),
				);
				const reflection = running ?? checkIn({ ...body.weeklyReflection });
				held = running === undefined ? [reflection, ...held] : held;
				return HttpResponse.json({ answeredAt: answered, weeklyReflection: reflection });
			},
		),
		http.get("*/user/check-ins", () => {
			reads.push("check-ins");
			return HttpResponse.json(held);
		}),
		...fake.handlers(),
	);
	return { writes, reads, checkIns: () => held };
}

it("answers the first question before any agreement card, which shows only after a Helpful answer", async () => {
	const fake = new ConversationFake();
	const question = fake.add({ kind: "USER", text: "How did my week go?" });
	const { reads } = serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("How did my week go?", {}, ROUTE_RENDER_WAIT);
	const stream = FakeEventSource.latest();
	assert.isDefined(stream);
	const turn = {
		id: "a9000000-0000-4000-8000-000000000001",
		conversationId: question.conversationId,
		requestId: "b9000000-0000-4000-8000-000000000001",
		surface: "APP",
		createdAt: "2026-10-09T09:10:00Z",
		attempt: 1,
		maxAttempts: 2,
		scopeEpoch: fake.scopeEpoch,
	};
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
		stream.emit("turn", {
			...turn,
			status: "RUNNING",
			partial: { activity: "WRITING", stage: "Thinking…", text: "You opened two" },
		});
	});
	await screen.findByRole("button", { name: "Stop answer" });
	expect(screen.queryByRole("region", CARD)).toBeNull();

	const answerText = "You opened two pull requests this week.";
	// The server stores the answer first, so it knows the answer that the person rates.
	const stored = fake.add({ kind: "ANSWER", text: answerText, turnId: turn.id });
	act(() => {
		stream.emit("entry", stored);
		stream.emit("turn", { ...turn, status: "DONE", finishedAt: "2026-10-09T09:10:06Z" });
	});
	const answer = await within(screen.getByRole("log")).findByText(answerText);
	// A complete answer alone is not yet a useful interaction, so nothing is read for the offer.
	expect(screen.queryByRole("region", CARD)).toBeNull();
	expect(reads).toStrictEqual([]);

	await userEvent.click(screen.getByRole("button", { name: /^Helpful/u }));
	const card = await screen.findByRole("region", CARD, ROUTE_RENDER_WAIT);
	expect(precedes(answer, card)).toBe(true);
	expect(
		within(card).getByRole("checkbox", { name: "Weekly reflection" }).getAttribute("aria-checked"),
	).toBe("false");
});

it("saves every ticked item and the answer in one request", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "Link the issue in the description.", vote: "HELPFUL" });
	const { writes, checkIns } = serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	const card = await screen.findByRole("region", CARD, ROUTE_RENDER_WAIT);
	await userEvent.click(within(card).getByRole("checkbox", { name: "Weekly reflection" }));
	await userEvent.click(within(card).getByRole("button", { name: "Save" }));

	await waitFor(() => expect(screen.queryByRole("region", CARD)).toBeNull());
	expect(writes).toStrictEqual([
		{
			request: "answer",
			body: {
				weeklyReflection: { weekday: "FRIDAY", localTime: "16:00", timeZone: browserTimeZone() },
			},
		},
	]);
	expect(checkIns()).toHaveLength(1);
	await screen.findByText(/Weekly reflection saved: every Friday at 16:00/u);
});

it("declines every item with Not now, in one request that names no item", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "Link the issue in the description.", vote: "HELPFUL" });
	const { writes, checkIns } = serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	const card = await screen.findByRole("region", CARD, ROUTE_RENDER_WAIT);
	await userEvent.click(within(card).getByRole("button", { name: "Not now" }));

	await waitFor(() => expect(screen.queryByRole("region", CARD)).toBeNull());
	expect(writes).toStrictEqual([{ request: "answer", body: {} }]);
	expect(checkIns()).toStrictEqual([]);
	await screen.findByText(/You can open these choices on Our work/u);
});

it("does not offer the card again once the person answered it", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "Link the issue in the description.", vote: "HELPFUL" });
	const { reads } = serve(fake, { answeredAt: "2026-12-01T10:00:00Z" });

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("Link the issue in the description.", {}, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(reads).toContain("first-agreement"));
	expect(screen.queryByRole("region", CARD)).toBeNull();
});

it("offers no card when no item holds: the person already keeps a weekly reflection", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "Link the issue in the description.", vote: "HELPFUL" });
	const { reads } = serve(fake, { checkIns: [checkIn({ state: "PAUSED" })] });

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("Link the issue in the description.", {}, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(reads).toContain("check-ins"));
	expect(screen.queryByRole("region", CARD)).toBeNull();
});

it("offers the weekly reflection again beside a goal follow-up or a stopped reflection", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "Link the issue in the description.", vote: "HELPFUL" });
	serve(fake, {
		checkIns: [
			checkIn({ aboutGoal: true }),
			checkIn({ id: "c1000000-0000-4000-8000-000000000002", state: "STOPPED" }),
		],
	});

	renderRouteAtWithRouter("/w/acme/conversation");
	const card = await screen.findByRole("region", CARD, ROUTE_RENDER_WAIT);
	within(card).getByRole("checkbox", { name: "Weekly reflection" });
});

it("keeps the card and writes nothing when the save fails, so the person can try again", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "Link the issue in the description.", vote: "HELPFUL" });
	const { checkIns } = serve(fake);
	server.use(
		http.put("*/user/first-agreement", () =>
			HttpResponse.json({ status: 503, title: "Service unavailable" }, { status: 503 }),
		),
	);

	renderRouteAtWithRouter("/w/acme/conversation");
	const card = await screen.findByRole("region", CARD, ROUTE_RENDER_WAIT);
	await userEvent.click(within(card).getByRole("checkbox", { name: "Weekly reflection" }));
	await userEvent.click(within(card).getByRole("button", { name: "Save" }));

	await within(card).findByText("We could not save your choices");
	expect(checkIns()).toStrictEqual([]);
	expect(screen.getByRole("region", CARD)).toBe(card);
	within(card).getByRole("checkbox", { name: "Weekly reflection" });
});

it("shows no card in an empty conversation after Our work read the choices in the same tab", async () => {
	const fake = new ConversationFake();
	serve(fake);
	const { router } = renderRouteAtWithRouter("/our-work");
	await userEvent.click(
		await screen.findByRole("button", { name: "Show choices" }, ROUTE_RENDER_WAIT),
	);
	await screen.findByRole("checkbox", { name: "Weekly reflection" });

	await act(async () => {
		await router.navigate({
			to: "/w/$workspaceSlug/conversation",
			params: { workspaceSlug: "acme" },
		});
	});
	await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("region", CARD)).toBeNull();
});
