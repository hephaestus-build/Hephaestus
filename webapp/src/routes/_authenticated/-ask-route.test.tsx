import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, type PathParams, http } from "msw";
import { beforeAll, beforeEach, expect, it } from "vitest";

import type { ConversationTurnRequest } from "@/api/types.gen";
import { PERSONAL_READINESS_COPY } from "@/lib/conversation-availability";
import { problemType } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import { mockFeatureFlags } from "@/runtime/feature-flags/testing";
import { ConversationFake } from "@/test/conversation-server";
import { FakeEventSource } from "@/test/fake-event-source";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const UNKNOWN_REQUEST = "a9999999-0000-4000-8000-000000000999";

beforeAll(async () => loadRouteCode("/ask"), ROUTE_RENDER_WAIT.timeout);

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
	renderRouteAt("/ask");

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
	screen.getByRole("heading", { level: 1, name: "Ask Hephaestus" });
	screen.getByText("This conversation is yours alone and belongs to no workspace.");
	screen.getByText(/^Hephaestus is an AI system\. Its answers can be wrong/u);
});

it("offers no thread, no Share with support and no read marker in the person's own place", async () => {
	const turn = fake.addTurn({ status: "DONE" });
	fake.add({ kind: "USER", text: "What should I practice next?", turnId: turn.id });
	fake.add({ kind: "ANSWER", text: "Try one smaller pull request this week.", turnId: turn.id });
	const { readMarks } = serve(fake);
	renderRouteAt("/ask");

	await screen.findByText("Try one smaller pull request this week.", {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("button", { name: /^Reply in thread/u })).toBeNull();
	expect(screen.queryByRole("button", { name: /^Share with support/u })).toBeNull();
	expect(readMarks).toStrictEqual([]);
});

it("brings the request that Open in app names into view", async () => {
	const turn = fake.addTurn({ status: "DONE" });
	fake.add({ kind: "USER", text: "Is my review comment too harsh?", turnId: turn.id });
	serve(fake);
	renderRouteAt(`/ask?request=${turn.id}`);

	await screen.findByText("Is my review comment too harsh?", {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("We could not open this request")).toBeNull();
});

it.each([
	{ link: "an unknown request", request: UNKNOWN_REQUEST },
	{ link: "a malformed link", request: "not-a-request" },
])("shows the one unavailable view for $link", async ({ request }) => {
	fake.add({ kind: "USER", text: "A question that must not show" });
	serve(fake);
	renderRouteAt(`/ask?request=${request}`);

	await screen.findByText("We could not open this request", {}, ROUTE_RENDER_WAIT);
	screen.getByText("The link may be wrong, or the request is not yours.");
	expect(screen.queryByText("A question that must not show")).toBeNull();
	expect(screen.getByRole("link", { name: "Open your conversation" }).getAttribute("href")).toBe(
		"/ask",
	);
});

/** A send refused because the person's AI is not ready: a 409 with the refusal's label code. */
async function sendRefused(code: string) {
	serve(fake);
	server.use(
		http.post("*/user/conversation/turns", () =>
			HttpResponse.json(
				{ status: 409, title: "Conflict", label: { code, text: "Hephaestus cannot answer yet." } },
				{ status: 409 },
			),
		),
	);
	const user = userEvent.setup();
	renderRouteAt("/ask");
	await user.type(
		await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT),
		QUESTION,
	);
	await user.keyboard("{Enter}");
}

const QUESTION = "How do I give kinder review comments?";

/** The words are back in the composer, not left as an unsent message with Retry. */
function expectWordsKept() {
	expect(
		screen.getByRole<HTMLTextAreaElement>("textbox", { name: "Message Hephaestus" }).value,
	).toBe(QUESTION);
	expect(screen.queryByRole("button", { name: /^Retry/u })).toBeNull();
}

it.each([
	{
		code: "conversation.refused.choice-required",
		readiness: "CHOOSE_AI",
		step: "Make your AI choice",
	},
	{ code: "conversation.refused.no-ai", readiness: "AI_OFF", step: "Change your AI choice" },
] as const)(
	"keeps the words, says why and offers the step when a send is refused with $code",
	async ({ code, readiness, step }) => {
		await sendRefused(code);
		await screen.findByText(PERSONAL_READINESS_COPY[readiness].title);
		expectWordsKept();
		expect(screen.getByRole("link", { name: step }).getAttribute("href")).toBe(
			"/settings#ai-choice",
		);
	},
);

it.each([
	{
		code: "conversation.refused.confirm-scope",
		says: "Your AI choice covers your work in a workspace, not the questions you ask here.",
	},
	{ code: "conversation.refused.not-set-up", says: PERSONAL_READINESS_COPY.NOT_SET_UP.title },
] as const)(
	"keeps the words and says why, with no step, when a send is refused with $code",
	async ({ code, says }) => {
		await sendRefused(code);
		await screen.findByText(says);
		expectWordsKept();
		expect(screen.queryByRole("link", { name: /AI choice/u })).toBeNull();
	},
);

it("shows a running request's status in the person's own place, and stops it", async () => {
	const running = fake.addTurn({
		status: "RUNNING",
		partial: { activity: "WRITING", stage: "Thinking…", text: "Start with one smaller change" },
	});
	fake.add({ kind: "USER", text: "How do I split a big pull request?", turnId: running.id });
	serve(fake);
	const user = userEvent.setup();
	renderRouteAt("/ask");

	await screen.findByText("How do I split a big pull request?", {}, ROUTE_RENDER_WAIT);
	// The status line is also announced, in a status region.
	screen.getByText("Writing…", { selector: "[role=status]" });
	await user.click(screen.getByRole("button", { name: "Stop answer" }));
	await waitFor(() => expect(fake.stops).toStrictEqual([running.id]));
});

/** Answers the next `count` personal sends busy, as the server does when authorization is busy. */
function busyFor(count: number) {
	const attempts: string[] = [];
	for (let answer = 0; answer < count; answer += 1) {
		server.use(
			http.post<PathParams, ConversationTurnRequest>(
				"*/user/conversation/turns",
				async ({ request }) => {
					const sent = await request.json();
					attempts.push(sent.requestId);
					return HttpResponse.json(
						{
							status: 503,
							title: "Service Unavailable",
							type: problemType("conversation-busy"),
							detail: "Hephaestus is busy with this conversation. Try again in a moment.",
						},
						{ status: 503, headers: { "Retry-After": "0" } },
					);
				},
				{ once: true },
			),
		);
	}
	return attempts;
}

it("sends a question in the person's own place again once, under the same request id, when Hephaestus is busy", async () => {
	serve(fake);
	const attempts = busyFor(1);
	const user = userEvent.setup();
	renderRouteAt("/ask");
	await user.type(
		await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT),
		`${QUESTION}{Enter}`,
	);

	await waitFor(() => expect(fake.submissions).toHaveLength(1));
	expect(attempts).toStrictEqual([fake.submissions[0]?.requestId]);
	expect(screen.queryByText(/busy with this conversation/u)).toBeNull();
	expect(screen.queryByRole("button", { name: /^Retry \(/u })).toBeNull();
});

it("keeps a question in the person's own place unsent, with Retry, when Hephaestus is still busy", async () => {
	serve(fake);
	const attempts = busyFor(2);
	const user = userEvent.setup();
	renderRouteAt("/ask");
	await user.type(
		await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT),
		`${QUESTION}{Enter}`,
	);

	await screen.findByText(
		"Not sent. Hephaestus is busy with this conversation. Try again in a moment.",
	);
	screen.getByText(QUESTION);
	screen.getByRole("button", { name: /^Retry \(/u });
	expect(attempts).toHaveLength(2);
	expect(fake.submissions).toStrictEqual([]);
});

/** The person's own conversation with one question and its answer, seen in a later scope. */
function seedAnsweredQuestion() {
	const turn = fake.addTurn({ status: "DONE" });
	fake.add({ kind: "USER", text: QUESTION, turnId: turn.id });
	fake.add({ kind: "ANSWER", text: "Name what works before what to change.", turnId: turn.id });
	fake.scopeEpoch = 3;
}

async function openDeleteDialog(user: ReturnType<typeof userEvent.setup>) {
	await user.click(
		await screen.findByRole("button", { name: "Delete this conversation" }, ROUTE_RENDER_WAIT),
	);
	return screen.findByRole("alertdialog");
}

it("deletes the whole conversation after the confirm step, and the person can ask again at once", async () => {
	seedAnsweredQuestion();
	serve(fake);
	const user = userEvent.setup();
	renderRouteAt("/ask");

	await openDeleteDialog(user);
	expect(fake.conversationDeletes).toBe(0);
	await user.click(screen.getByRole("button", { name: "Delete conversation" }));

	await screen.findByText("Ask Hephaestus about your work");
	expect(fake.conversationDeletes).toBe(1);
	expect(screen.queryByText(QUESTION)).toBeNull();
	expect(screen.queryByText("Name what works before what to change.")).toBeNull();
	expect(screen.queryByRole("button", { name: "Delete this conversation" })).toBeNull();
	const composer = screen.getByRole("textbox", { name: "Message Hephaestus" });
	await waitFor(() => expect(document.activeElement).toBe(composer));

	await user.type(composer, "A new question{Enter}");
	await screen.findByText("A new question");
	expect(fake.submissions.map(({ text }) => text)).toStrictEqual(["A new question"]);
});

it("offers no vote on an answer in the person's own place", async () => {
	seedAnsweredQuestion();
	serve(fake);
	renderRouteAt("/ask");

	await screen.findByText("Name what works before what to change.", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("button", { name: /^Helpful/u })).toBeNull();
	expect(screen.queryByRole("button", { name: /^Not helpful/u })).toBeNull();
});

it("deletes nothing when the person cancels", async () => {
	seedAnsweredQuestion();
	serve(fake);
	const user = userEvent.setup();
	renderRouteAt("/ask");

	await openDeleteDialog(user);
	await user.click(screen.getByRole("button", { name: "Cancel" }));

	await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
	expect(fake.conversationDeletes).toBe(0);
	screen.getByText(QUESTION);
});

it("keeps the conversation and shows the server's words when the delete fails, and Try again deletes it", async () => {
	seedAnsweredQuestion();
	serve(fake);
	server.use(
		http.delete(
			"*/user/conversation",
			() =>
				HttpResponse.json(
					{ status: 500, title: "Internal Server Error", detail: "The delete did not finish." },
					{ status: 500 },
				),
			{ once: true },
		),
	);
	const user = userEvent.setup();
	renderRouteAt("/ask");

	const dialog = await openDeleteDialog(user);
	await user.click(screen.getByRole("button", { name: "Delete conversation" }));

	await waitFor(() => expect(dialog.textContent).toContain("The delete did not finish."));
	screen.getByText(QUESTION);
	await user.click(screen.getByRole("button", { name: "Try again" }));

	await screen.findByText("Ask Hephaestus about your work");
	expect(fake.conversationDeletes).toBe(1);
});

it("keeps the person's history to read and delete, with no composer, while the operator has not switched asking on", async () => {
	seedAnsweredQuestion();
	fake.canAsk = false;
	serve(fake);
	renderRouteAt("/ask");

	await screen.findByText(QUESTION, {}, ROUTE_RENDER_WAIT);
	screen.getByText(PERSONAL_READINESS_COPY.NOT_SET_UP.title);
	expect(screen.queryByRole("textbox", { name: "Message Hephaestus" })).toBeNull();
	expect(screen.queryByRole("button", { name: /^Try again/u })).toBeNull();
	screen.getByRole("button", { name: "Delete this conversation" });
});
