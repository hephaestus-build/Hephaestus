import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse, type PathParams } from "msw";
import { beforeAll, afterEach, assert, expect, it, vi } from "vitest";

import type { ConversationTurnRequest } from "@/api/types.gen";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import {
	conversationEntriesOptions,
	conversationOptions,
} from "@/modules/mentoring/sessions/conversation-cache";
import { deferred, nextFrame } from "@/test/async";
import { ConversationFake } from "@/test/conversation-server";
import { FakeEventSource } from "@/test/fake-event-source";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

beforeAll(async () => {
	await loadRouteCode("/w/acme/conversation");
}, ROUTE_RENDER_WAIT.timeout);

/** The workspaces of `fakes`, each with its own conversation, for a member whose Hephaestus can answer. */
function serve(...fakes: ConversationFake[]) {
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json(fakes.map(({ workspaceSlug }) => workspaceListItem(workspaceSlug))),
		),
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
		...fakes.flatMap((fake) => fake.handlers()),
	);
}

afterEach(() => {
	server.events.removeAllListeners();
	vi.stubGlobal("ResizeObserver", ObserverStub);
	document.documentElement.style.removeProperty("font-size");
});

/** What a browser reports for an element `width` CSS pixels wide. */
function sizeEntry(target: Element, width: number, height = 800): ResizeObserverEntry {
	const box = [{ inlineSize: width, blockSize: height }];
	return {
		target,
		contentRect: {
			x: 0,
			y: 0,
			width,
			height,
			top: 0,
			left: 0,
			right: width,
			bottom: height,
			toJSON: () => ({ width, height }),
		},
		contentBoxSize: box,
		borderBoxSize: box,
		devicePixelContentBoxSize: box,
	};
}

/**
 * jsdom lays nothing out, so the page cannot measure the region its conversation and thread share,
 * and a thread shows as a drawer. This gives the region `width` CSS pixels at a root text size of
 * `textPx`, the browser's default unless the reader changed it: every element observed reports the
 * width once observing starts, as in a browser. The resize function reports a new width, as a
 * window resize or a sidebar toggle does.
 */
function giveRoom(width: number, textPx = 16) {
	document.documentElement.style.fontSize = `${textPx}px`;
	let current = width;
	const observed = new Set<{
		onResize: ResizeObserverCallback;
		observer: ResizeObserver;
		target: Element;
	}>();
	class ReportingResizeObserver implements ResizeObserver {
		readonly #onResize: ResizeObserverCallback;
		constructor(onResize: ResizeObserverCallback) {
			this.#onResize = onResize;
		}
		observe(target: Element) {
			observed.add({ onResize: this.#onResize, observer: this, target });
			// A browser reports the first size after `observe` returns, never inside it.
			queueMicrotask(() => this.#onResize([sizeEntry(target, current)], this));
		}
		unobserve = vi.fn();
		disconnect() {
			for (const check of observed) {
				if (check.observer === this) {
					observed.delete(check);
				}
			}
		}
	}
	vi.stubGlobal("ResizeObserver", ReportingResizeObserver);
	return {
		observed,
		resize: (next: number, height = 800) => {
			current = next;
			act(() => {
				for (const { onResize, observer, target } of observed) {
					onResize([sizeEntry(target, next, height)], observer);
				}
			});
		},
	};
}

/** Room for the thread's 26rem column beside a 24rem conversation, at the default 16px text. */
const ROOMY = 1024;

/** The live stream the page opened, once it has opened one. */
async function liveStream(): Promise<FakeEventSource> {
	return waitFor(() => {
		const stream = FakeEventSource.latest();
		assert.isDefined(stream);
		return stream;
	}, ROUTE_RENDER_WAIT);
}

/** Hephaestus's answer while it streams: each new word is its own element, so match the whole paragraph. */
function streamedText(text: string) {
	return (_content: string, element: Element | null) =>
		element?.tagName === "P" && element.textContent === text;
}

/** Whether the one button with this name is pressed, as the page says it. */
function pressed(name: RegExp) {
	return screen.getByRole("button", { name }).getAttribute("aria-pressed");
}

/** The `cursor` of each read of the pages whose path ends with `path`, in order. */
function recordPageReads(path: string): (string | null)[] {
	const cursors: (string | null)[] = [];
	server.events.on("request:start", ({ request }) => {
		const url = new URL(request.url);
		if (url.pathname.endsWith(path)) {
			cursors.push(url.searchParams.get("cursor"));
		}
	});
	return cursors;
}

/** Fails the first read of an older page, the one with a cursor, and lets every other read through. */
function failFirstOlderRead(path: string) {
	let failed = false;
	return http.get(path, ({ request }) => {
		if (failed || !new URL(request.url).searchParams.has("cursor")) {
			return;
		}
		failed = true;
		return HttpResponse.json({ status: 503 }, { status: 503 });
	});
}

it("leaves an unsent draft behind in its own workspace", async () => {
	const acme = new ConversationFake("acme");
	const beta = new ConversationFake("beta");
	serve(acme, beta);

	const { router } = renderRouteAtWithRouter("/w/acme/conversation");
	await userEvent.type(
		await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT),
		"Private draft from acme",
	);
	await act(async () => {
		await router.navigate({
			to: "/w/$workspaceSlug/conversation",
			params: { workspaceSlug: "beta" },
		});
	});
	await waitFor(() => expect(router.state.location.pathname).toBe("/w/beta/conversation"));
	const composer = await screen.findByRole("textbox", { name: "Message Hephaestus" });
	expect(composer).toHaveProperty("value", "");
	await userEvent.type(composer, "{Enter}");
	expect(beta.submissions).toStrictEqual([]);
});

it("says under the conversation that an AI system answers, naming the workspace from the reader's list", async () => {
	const fake = new ConversationFake("acme");
	fake.add({ kind: "USER", text: "A question" });
	fake.add({ kind: "ANSWER", text: "An answer" });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	const composer = await screen.findByRole(
		"textbox",
		{ name: "Message Hephaestus" },
		ROUTE_RENDER_WAIT,
	);
	await screen.findByText("An answer");
	const described = composer.getAttribute("aria-describedby");
	assert(described !== null, "The composer names its description");
	await waitFor(() =>
		expect(document.getElementById(described)?.textContent).toContain(
			"Hephaestus is an AI system that the acme workspace uses. Its answers can be wrong, so check anything important before you rely on it.",
		),
	);
});

it("opens at the newest messages and reads older ones above them", async () => {
	const fake = new ConversationFake("acme", { pageSize: 2 });
	fake.add({ kind: "USER", text: "The oldest question" });
	fake.add({ kind: "ANSWER", text: "A middle answer" });
	fake.add({ kind: "USER", text: "The newest question" });
	const reads = recordPageReads("/conversations/main/entries");
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("The newest question", {}, ROUTE_RENDER_WAIT);
	screen.getByText("A middle answer");
	// jsdom lays out nothing, so the view is at the start of the list and reads the older page itself,
	// as a browser does when the newest page fits the view.
	await screen.findByText("The oldest question");
	expect(reads).toStrictEqual([null, "2"]);
});

it("says older messages are loading once Retry reads them again after they failed", async () => {
	const fake = new ConversationFake("acme", { pageSize: 2 });
	fake.add({ kind: "USER", text: "The oldest question" });
	fake.add({ kind: "ANSWER", text: "A middle answer" });
	fake.add({ kind: "USER", text: "The newest question" });
	serve(fake);
	const held = deferred();
	// The view starts at the start of the list in jsdom, so the older page is read at once. It fails.
	server.use(failFirstOlderRead("*/workspaces/acme/mentoring/conversations/:conversation/entries"));

	renderRouteAtWithRouter("/w/acme/conversation");
	try {
		await screen.findByText("The newest question", {}, ROUTE_RENDER_WAIT);
		const retry = await screen.findByRole("button", { name: "Retry" });
		screen.getByText("We could not load earlier messages.");

		// The read Retry starts is held open, so the line shows what is on screen while it runs.
		server.use(
			http.get(
				"*/workspaces/acme/mentoring/conversations/:conversation/entries",
				async () => {
					await held.promise;
					return fake.read({ content: fake.entries.slice(0, 1) });
				},
				{ once: true },
			),
		);
		await userEvent.click(retry);
		await screen.findByText("Loading earlier messages…");
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();

		held.resolve();
		await screen.findByText("The oldest question");
		expect(screen.queryByText("Loading earlier messages…")).toBeNull();
	} finally {
		held.resolve();
	}
});

it("offers the composer only once the conversation is read, so a message sent from it shows", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "How did my week go?" });
	serve(fake);
	const held = deferred();
	server.use(
		http.get(
			"*/workspaces/acme/mentoring/conversations/:conversation/entries",
			async () => {
				await held.promise;
				return HttpResponse.json({ status: 503 }, { status: 503 });
			},
			{ once: true },
		),
	);

	renderRouteAtWithRouter("/w/acme/conversation");
	try {
		// The first read is on the way. A message sent now has no page to land in, so nothing takes one.
		await screen.findByText("Loading the conversation…", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("textbox", { name: "Message Hephaestus" })).toBeNull();

		held.resolve();
		const retry = await screen.findByRole("button", { name: "Retry" });
		screen.getByText("We could not load these messages");
		expect(screen.queryByRole("textbox", { name: "Message Hephaestus" })).toBeNull();
		expect(fake.submissions).toStrictEqual([]);

		await userEvent.click(retry);
		await screen.findByText("How did my week go?");
		await userEvent.type(
			screen.getByRole("textbox", { name: "Message Hephaestus" }),
			"Is my description clear?{Enter}",
		);
		await waitFor(() =>
			expect(fake.submissions.map(({ text }) => text)).toStrictEqual(["Is my description clear?"]),
		);
		await screen.findByText("Is my description clear?");
	} finally {
		held.resolve();
	}
});

it("gives a draft back once Retry reads a conversation that could not be read on the way back to it", async () => {
	const acme = new ConversationFake("acme");
	acme.add({ kind: "USER", text: "How did my week go?" });
	const beta = new ConversationFake("beta");
	serve(acme, beta);

	const { router, queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("How did my week go?", {}, ROUTE_RENDER_WAIT);
	await userEvent.type(
		screen.getByRole("textbox", { name: "Message Hephaestus" }),
		"Half a question",
	);
	await act(async () => {
		await router.navigate({
			to: "/w/$workspaceSlug/conversation",
			params: { workspaceSlug: "beta" },
		});
	});
	await waitFor(() => expect(router.state.location.pathname).toBe("/w/beta/conversation"));
	await screen.findByRole("textbox", { name: "Message Hephaestus" });

	// Nothing shows acme's messages now. Only their pages leave the cache, as unused data does after
	// a while, so the way back reads them first. The draft is not part of the cache.
	const acmePages = conversationEntriesOptions("acme").queryKey;
	queryClient.removeQueries({ queryKey: acmePages, exact: true, type: "inactive" });
	expect(queryClient.getQueryState(acmePages)).toBeUndefined();
	server.use(
		http.get(
			"*/workspaces/acme/mentoring/conversations/:conversation/entries",
			() => HttpResponse.json({ status: 503 }, { status: 503 }),
			{ once: true },
		),
	);

	await act(async () => {
		await router.navigate({
			to: "/w/$workspaceSlug/conversation",
			params: { workspaceSlug: "acme" },
		});
	});
	const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
	screen.getByText("We could not load these messages");
	expect(screen.queryByRole("textbox", { name: "Message Hephaestus" })).toBeNull();

	await userEvent.click(retry);
	await screen.findByText("How did my week go?");
	expect(screen.getByRole("textbox", { name: "Message Hephaestus" })).toHaveProperty(
		"value",
		"Half a question",
	);
	expect(acme.submissions).toStrictEqual([]);
	expect(beta.submissions).toStrictEqual([]);
});

it("brings a linked message into view on a cold load, reading older pages until it arrives", async () => {
	const fake = new ConversationFake("acme", { pageSize: 2 });
	const linked = fake.add({ kind: "ANSWER", text: "The linked answer" });
	fake.add({ kind: "USER", text: "A later question" });
	fake.add({ kind: "ANSWER", text: "A later answer" });
	fake.add({ kind: "USER", text: "The newest question" });
	fake.add({ kind: "ANSWER", text: "The newest answer" });
	const reads = recordPageReads("/conversations/main/entries");
	serve(fake);

	renderRouteAtWithRouter(`/w/acme/conversation?entry=${linked.id}`);
	await screen.findByText("The linked answer", {}, ROUTE_RENDER_WAIT);
	expect(reads).toStrictEqual([null, "4", "2"]);
});

it("says when a linked message is not in the conversation, after reading every older page", async () => {
	const fake = new ConversationFake("acme", { pageSize: 2 });
	fake.add({ kind: "USER", text: "The oldest question" });
	fake.add({ kind: "ANSWER", text: "A later answer" });
	fake.add({ kind: "USER", text: "The newest question" });
	const reads = recordPageReads("/conversations/main/entries");
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation?entry=e9999999-0000-4000-8000-000000000000");
	await screen.findByText(
		"We could not find that message. It may have been deleted.",
		{},
		ROUTE_RENDER_WAIT,
	);
	expect(reads).toStrictEqual([null, "2"]);
});

it("brings a linked reply into view inside its thread, reading older replies until it arrives", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake("acme", { pageSize: 1 });
	const parent = fake.add({ kind: "USER", text: "How did my week go?" });
	const linked = fake.add({
		kind: "ANSWER",
		text: "Share blockers earlier next time.",
		parentEntryId: parent.id,
	});
	fake.add({ kind: "USER", text: "Why?", parentEntryId: parent.id });
	fake.add({
		kind: "ANSWER",
		text: "Two pull requests waited a day.",
		parentEntryId: parent.id,
	});
	const reads = recordPageReads(`/entries/${parent.id}/thread`);
	serve(fake);

	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}&entry=${linked.id}`);
	const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await within(panel).findByText("Share blockers earlier next time.");
	expect(reads).toStrictEqual([null, "3", "2"]);
});

it("shows a sent message at once and keeps its request id when a failed send is retried", async () => {
	const fake = new ConversationFake();
	serve(fake);
	const held = deferred();
	const attempts: ConversationTurnRequest[] = [];
	server.use(
		http.post<PathParams, ConversationTurnRequest>(
			"*/workspaces/acme/mentoring/conversations/:conversation/turns",
			async ({ request }) => {
				attempts.push(await request.json());
				await held.promise;
				return HttpResponse.json(
					{
						type: "about:blank",
						status: 409,
						detail:
							"Hephaestus is still answering. Wait for an answer before you send more messages.",
					},
					{ status: 409 },
				);
			},
			{ once: true },
		),
	);

	renderRouteAtWithRouter("/w/acme/conversation");
	await userEvent.type(
		await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT),
		"Is my description clear?{Enter}",
	);
	// On screen before the server answers.
	await screen.findByText("Is my description clear?");
	held.resolve();

	await screen.findByText(
		"Not sent. Hephaestus is still answering. Wait for an answer before you send more messages.",
	);
	await userEvent.click(screen.getByRole("button", { name: /^Retry \(/u }));
	await waitFor(() => expect(fake.submissions).toHaveLength(1));
	expect(fake.submissions[0]?.requestId).toBe(attempts[0]?.requestId);
	await waitFor(() => expect(screen.queryByText(/Not sent/u)).toBeNull());
	expect(screen.getAllByText("Is my description clear?")).toHaveLength(1);
});

it("keeps a successful send visible through an in-flight reread", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "Before the reconnect" });
	serve(fake);
	const postStarted = deferred();
	const postAnswer = deferred();
	const pagesStarted = deferred();
	const pagesAnswer = deferred();
	server.use(
		http.post<PathParams, ConversationTurnRequest>(
			"*/workspaces/acme/mentoring/conversations/:conversation/turns",
			async ({ request }) => {
				const body = await request.json();
				fake.submissions.push(body);
				const turn = fake.addTurn({ status: "QUEUED", requestId: body.requestId });
				const question = fake.add({
					kind: "USER",
					text: body.text,
					requestId: body.requestId,
					turnId: turn.id,
				});
				postStarted.resolve();
				await postAnswer.promise;
				return HttpResponse.json({ turn, question });
			},
			{ once: true },
		),
	);

	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	try {
		await screen.findByText("Before the reconnect", {}, ROUTE_RENDER_WAIT);
		const stream = await liveStream();
		act(() => stream.open());
		const composer = screen.getByRole("textbox", { name: "Message Hephaestus" });
		await userEvent.type(composer, "A question that must stay visible{Enter}");
		await postStarted.promise;

		// Hold the reread open as the stored send arrives.
		server.use(
			http.get(
				"*/workspaces/acme/mentoring/conversations/:conversation/entries",
				async () => {
					const page = { content: [...fake.entries] };
					const captured = fake.read(page);
					pagesStarted.resolve();
					await pagesAnswer.promise;
					return captured;
				},
				{ once: true },
			),
		);
		act(() => stream.emit("snapshot", fake.conversation()));
		await pagesStarted.promise;
		postAnswer.resolve();
		await waitFor(() => expect(queryClient.isMutating()).toBe(0));

		// The developer can keep writing after the POST has succeeded, while the read still waits.
		await userEvent.type(composer, "The next question is still a draft");
		expect(screen.getAllByText("A question that must stay visible")).toHaveLength(1);
		expect(screen.queryByRole("button", { name: /^Retry \(/u })).toBeNull();

		pagesAnswer.resolve();
		// No turn runs before it, so its own status line waits for Hephaestus, as S1 words it. The line
		// shows once the turn stays queued past a second, and both the line and its status say it.
		await screen.findAllByText("Waiting to start…", {}, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0));
		expect(screen.getAllByText("A question that must stay visible")).toHaveLength(1);
		expect(fake.submissions.map(({ text }) => text)).toStrictEqual([
			"A question that must stay visible",
		]);
		expect(composer).toHaveProperty("value", "The next question is still a draft");
	} finally {
		postAnswer.resolve();
		pagesAnswer.resolve();
	}
});

it("copies and discards only one failed send without deleting stored messages or another draft", async () => {
	const user = userEvent.setup();
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "A message the server already stored" });
	serve(fake);
	const attempts: ConversationTurnRequest[] = [];
	const deletes: string[] = [];
	server.use(
		// Records every message deletion the app asks for, then lets the fake answer it: a resolver that
		// returns nothing passes the request on to the next handler.
		http.delete("*/workspaces/acme/mentoring/entries/:entryId", ({ request }) => {
			deletes.push(request.url);
		}),
		http.post<PathParams, ConversationTurnRequest>(
			"*/workspaces/acme/mentoring/conversations/:conversation/turns",
			async ({ request }) => {
				attempts.push(await request.json());
				return HttpResponse.json(
					{ status: 503, detail: "The server could not store this message." },
					{ status: 503 },
				);
			},
		),
	);

	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	const composer = await screen.findByRole(
		"textbox",
		{ name: "Message Hephaestus" },
		ROUTE_RENDER_WAIT,
	);
	await user.type(composer, "The failed question to copy and discard{Enter}");
	await screen.findByText("Not sent. The server could not store this message.");
	await user.type(composer, "Another failed question to keep{Enter}");
	await waitFor(() =>
		expect(screen.getAllByText("Not sent. The server could not store this message.")).toHaveLength(
			2,
		),
	);
	await user.type(composer, "An unrelated draft still being written");

	const failed = screen
		.getByText("The failed question to copy and discard")
		.closest<HTMLElement>("[data-slot=message]");
	assert.isNotNull(failed);
	await user.click(within(failed).getByRole("button", { name: /^Copy message \(/u }));
	await expect(navigator.clipboard.readText()).resolves.toBe(
		"The failed question to copy and discard",
	);
	await within(failed).findByText("Copied", { selector: "[aria-live=polite]" });
	await user.click(within(failed).getByRole("button", { name: /^Delete message \(/u }));

	await waitFor(() =>
		expect(screen.queryByText("The failed question to copy and discard")).toBeNull(),
	);
	await waitFor(() => expect(queryClient.isMutating()).toBe(0));
	expect(screen.queryByRole("alertdialog")).toBeNull();
	screen.getByText("A message the server already stored");
	screen.getByText("Another failed question to keep");
	expect(screen.getAllByText("Not sent. The server could not store this message.")).toHaveLength(1);
	expect(screen.getAllByRole("button", { name: /^Retry \(/u })).toHaveLength(1);
	expect(composer).toHaveProperty("value", "An unrelated draft still being written");
	expect(attempts.map(({ text }) => text)).toStrictEqual([
		"The failed question to copy and discard",
		"Another failed question to keep",
	]);
	expect(deletes).toStrictEqual([]);
	expect(fake.deletes).toStrictEqual([]);
});

it("sends a follow-up while Hephaestus answers, and stops the running turn", async () => {
	const fake = new ConversationFake();
	const running = fake.addTurn({
		status: "RUNNING",
		partial: { activity: "WRITING", stage: "Thinking…", text: "Your last pull request" },
	});
	fake.add({ kind: "USER", text: "What about my last pull request?", turnId: running.id });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText(streamedText("Your last pull request"), {}, ROUTE_RENDER_WAIT);
	await userEvent.type(
		screen.getByRole("textbox", { name: "Message Hephaestus" }),
		"And the one before?{Enter}",
	);
	await waitFor(() =>
		expect(fake.submissions.map(({ text }) => text)).toStrictEqual(["And the one before?"]),
	);
	await screen.findByText("Next in queue");

	// One Stop for the running answer, beside Send; the status line in the log offers none.
	expect(
		within(screen.getByRole("log")).queryByRole("button", { name: /^Stop answer/u }),
	).toBeNull();
	await userEvent.click(screen.getByRole("button", { name: "Stop answer" }));
	await waitFor(() => expect(fake.stops).toStrictEqual([running.id]));
});

it("shows a Stop that won the race as stopped, and a late frame of that turn does not bring its answer back", async () => {
	const fake = new ConversationFake();
	const running = fake.addTurn({
		status: "RUNNING",
		partial: { activity: "WRITING", stage: "Thinking…", text: "Your last pull request" },
	});
	fake.add({ kind: "USER", text: "What about my last pull request?", turnId: running.id });
	serve(fake);

	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText(streamedText("Your last pull request"), {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	const beforeStop = { ...running };
	await userEvent.click(screen.getByRole("button", { name: "Stop answer" }));
	await within(screen.getByRole("log")).findByText("Stopped");

	// A frame sent before Stop arrives after it.
	act(() => {
		stream.emit("turn", {
			...beforeStop,
			partial: {
				activity: "WRITING",
				stage: "Thinking…",
				text: "Your last pull request was merged",
			},
		});
	});
	await waitFor(() => expect(queryClient.isFetching()).toBe(0));
	await act(async () => nextFrame());
	expect(screen.queryByText(streamedText("Your last pull request was merged"))).toBeNull();
	expect(screen.queryByRole("button", { name: "Stop answer" })).toBeNull();
	expect(fake.entries.filter(({ kind }) => kind === "ANSWER")).toStrictEqual([]);
});

it("shows the answer, not Stopped, when the answer's commit won the race with Stop", async () => {
	const fake = new ConversationFake();
	const running = fake.addTurn({
		status: "RUNNING",
		partial: { activity: "WRITING", stage: "Thinking…", text: "Your last pull request" },
	});
	fake.add({ kind: "USER", text: "What about my last pull request?", turnId: running.id });
	fake.committedAnswer = "Your last pull request was merged on Monday.";
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText(streamedText("Your last pull request"), {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	await userEvent.click(screen.getByRole("button", { name: "Stop answer" }));
	await waitFor(() => expect(fake.stops).toStrictEqual([running.id]));

	// The answer entry comes on the stream, as the commit sent it.
	const answer = fake.entries.find(({ kind }) => kind === "ANSWER");
	assert.isDefined(answer);
	act(() => {
		stream.emit("entry", answer);
	});
	await within(screen.getByRole("log")).findByText("Your last pull request was merged on Monday.");
	expect(within(screen.getByRole("log")).queryByText("Stopped")).toBeNull();
	expect(screen.queryByRole("button", { name: "Stop answer" })).toBeNull();
});

it("votes on Hephaestus's message, and clears the vote when the pressed vote is pressed again", async () => {
	const fake = new ConversationFake();
	const answer = fake.add({ kind: "ANSWER", text: "Link the issue in the description." });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	const helpful = await screen.findByRole("button", { name: /^Helpful/u }, ROUTE_RENDER_WAIT);
	await userEvent.click(helpful);
	await waitFor(() =>
		expect(screen.getByRole("button", { name: /^Helpful/u }).getAttribute("aria-pressed")).toBe(
			"true",
		),
	);
	await userEvent.click(screen.getByRole("button", { name: /^Helpful/u }));
	await waitFor(() =>
		expect(fake.votes).toStrictEqual([
			{ entryId: answer.id, vote: "HELPFUL" },
			{ entryId: answer.id, vote: null },
		]),
	);
	expect(screen.getByRole("button", { name: /^Helpful/u }).getAttribute("aria-pressed")).toBe(
		"false",
	);
	expect(screen.getByRole("button", { name: /^Not helpful/u }).getAttribute("aria-pressed")).toBe(
		"false",
	);
});

it("takes an optimistic vote back when the server refuses it", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "Link the issue in the description." });
	serve(fake);
	server.use(
		http.put("*/workspaces/acme/mentoring/entries/:entryId/vote", () =>
			HttpResponse.json({ status: 503 }, { status: 503 }),
		),
	);

	renderRouteAtWithRouter("/w/acme/conversation");
	await userEvent.click(
		await screen.findByRole("button", { name: /^Helpful/u }, ROUTE_RENDER_WAIT),
	);
	await screen.findByText("We could not save your vote. Try again.");
	expect(screen.getByRole("button", { name: /^Helpful/u }).getAttribute("aria-pressed")).toBe(
		"false",
	);
});

it("keeps the newest vote on screen when the answer and the live event of an earlier one arrive late, so pressing it again clears it", async () => {
	const fake = new ConversationFake();
	const answer = fake.add({ kind: "ANSWER", text: "Link the issue in the description." });
	serve(fake);
	const answers = [deferred(), deferred()];
	const waiting = [...answers];
	const arrived: string[] = [];
	server.use(
		http.put("*/workspaces/acme/mentoring/entries/:entryId/vote", async ({ request }) => {
			arrived.push(await request.clone().text());
			await waiting.shift()?.promise;
		}),
	);

	renderRouteAtWithRouter("/w/acme/conversation");
	await userEvent.click(
		await screen.findByRole("button", { name: /^Helpful/u }, ROUTE_RENDER_WAIT),
	);
	const stream = await liveStream();
	act(() => stream.open());
	await waitFor(() => expect(arrived).toHaveLength(1));
	await userEvent.click(screen.getByRole("button", { name: /^Not helpful/u }));
	await waitFor(() => expect(pressed(/^Not helpful/u)).toBe("true"));

	answers[0]?.resolve();
	await waitFor(() => expect(arrived).toHaveLength(2));
	await act(async () => {
		stream.emit("entry", { ...answer, vote: "HELPFUL" });
		await nextFrame();
	});
	expect(pressed(/^Not helpful/u)).toBe("true");
	expect(pressed(/^Helpful/u)).toBe("false");

	await userEvent.click(screen.getByRole("button", { name: /^Not helpful/u }));
	answers[1]?.resolve();
	await waitFor(() =>
		expect(fake.votes).toStrictEqual([
			{ entryId: answer.id, vote: "HELPFUL" },
			{ entryId: answer.id, vote: "NOT_HELPFUL" },
			{ entryId: answer.id, vote: null },
		]),
	);
	expect(pressed(/^Not helpful/u)).toBe("false");
	expect(pressed(/^Helpful/u)).toBe("false");
});

it("shows a vote on a reply in a thread while it is on its way", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "USER", text: "How did my week go?" });
	fake.add({ kind: "ANSWER", text: "Share blockers earlier.", parentEntryId: parent.id });
	serve(fake);
	const answer = deferred();
	server.use(
		http.put("*/workspaces/acme/mentoring/entries/:entryId/vote", async () => {
			await answer.promise;
		}),
	);

	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await userEvent.click(await within(panel).findByRole("button", { name: /^Helpful/u }));
	await waitFor(() => expect(pressed(/^Helpful/u)).toBe("true"));
	expect(fake.votes).toHaveLength(0);

	answer.resolve();
	await waitFor(() => expect(fake.votes).toHaveLength(1));
	await nextFrame();
	expect(pressed(/^Helpful/u)).toBe("true");
});

it("shows no vote when the server refuses two votes cast in a row, since it saved neither", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "Link the issue in the description." });
	serve(fake);
	const refuse = deferred();
	server.use(
		http.put("*/workspaces/acme/mentoring/entries/:entryId/vote", async () => {
			await refuse.promise;
			return HttpResponse.json({ status: 503 }, { status: 503 });
		}),
	);

	renderRouteAtWithRouter("/w/acme/conversation");
	await userEvent.click(
		await screen.findByRole("button", { name: /^Helpful/u }, ROUTE_RENDER_WAIT),
	);
	await userEvent.click(screen.getByRole("button", { name: /^Not helpful/u }));
	refuse.resolve();
	await waitFor(() => expect(pressed(/^Not helpful/u)).toBe("false"));
	expect(pressed(/^Helpful/u)).toBe("false");
});

it("deletes the developer's own message once they confirm", async () => {
	const fake = new ConversationFake();
	const question = fake.add({ kind: "USER", text: "Something I should not have pasted" });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await userEvent.click(
		await screen.findByRole("button", { name: /^Delete message/u }, ROUTE_RENDER_WAIT),
	);
	const dialog = await screen.findByRole("alertdialog", { name: "Delete this message?" });
	await userEvent.click(within(dialog).getByRole("button", { name: "Delete message" }));
	await screen.findByText("This message was deleted.");
	expect(fake.deletes).toStrictEqual([question.id]);
	expect(screen.queryByText("Something I should not have pasted")).toBeNull();
});

it("deletes the whole conversation once the developer confirms, and shows it empty", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "Something I should not have pasted" });
	fake.add({ kind: "ANSWER", text: "An answer that used it" });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("An answer that used it", {}, ROUTE_RENDER_WAIT);
	await userEvent.click(screen.getByRole("button", { name: "Conversation options" }));
	await userEvent.click(await screen.findByRole("menuitem", { name: "Delete this conversation" }));
	const dialog = await screen.findByRole("alertdialog", { name: "Delete this conversation?" });
	expect(fake.conversationDeletes).toBe(0);
	await userEvent.click(within(dialog).getByRole("button", { name: "Delete conversation" }));

	await waitFor(() => expect(screen.queryByText("An answer that used it")).toBeNull());
	expect(screen.queryByText("Something I should not have pasted")).toBeNull();
	expect(fake.conversationDeletes).toBe(1);
	expect(screen.queryByText("We could not delete this conversation. Try again.")).toBeNull();
});

it("closes the open thread and leaves none of its words when the conversation is deleted", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "ANSWER", text: "A parent answer to delete" });
	fake.add({ kind: "USER", text: "A reply to delete", parentEntryId: parent.id });
	serve(fake);

	const { router } = renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await within(panel).findByText("A reply to delete");
	await userEvent.click(screen.getByRole("button", { name: "Conversation options" }));
	await userEvent.click(await screen.findByRole("menuitem", { name: "Delete this conversation" }));
	const dialog = await screen.findByRole("alertdialog", { name: "Delete this conversation?" });
	await userEvent.click(within(dialog).getByRole("button", { name: "Delete conversation" }));

	await waitFor(() => expect(screen.queryByRole("complementary", { name: "Thread" })).toBeNull());
	await waitFor(() => expect(screen.queryByText("A parent answer to delete")).toBeNull());
	expect(screen.queryByText("A reply to delete")).toBeNull();
	expect(router.state.location.search).not.toHaveProperty("thread");
});

it("leaves no words in an open thread when the conversation is deleted somewhere else", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "ANSWER", text: "A parent answer deleted elsewhere" });
	fake.add({ kind: "USER", text: "A reply deleted elsewhere", parentEntryId: parent.id });
	serve(fake);

	const { queryClient } = renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await within(panel).findByText("A reply deleted elsewhere");
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	await waitFor(() => expect(queryClient.isFetching()).toBe(0));

	// Another device deletes the conversation: the stream starts over with a snapshot of the new scope,
	// and the server no longer has the thread.
	fake.entries.length = 0;
	fake.scopeEpoch = 1;
	act(() => {
		stream.emit("snapshot", fake.conversation());
	});

	await within(panel).findByText("We could not find this thread");
	expect(screen.queryByText("A reply deleted elsewhere")).toBeNull();
	expect(screen.queryByText("A parent answer deleted elsewhere")).toBeNull();
});

/** The server stores the next question, but its answer to the request never arrives. */
function loseNextResponse(fake: ConversationFake) {
	server.use(
		http.post<PathParams, ConversationTurnRequest>(
			"*/workspaces/acme/mentoring/conversations/:conversation/turns",
			async ({ request }) => {
				const { text, requestId } = await request.json();
				fake.add({ kind: "USER", text, requestId });
				return HttpResponse.error();
			},
			{ once: true },
		),
	);
}

async function ask(text: string) {
	await userEvent.type(
		await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT),
		`${text}{Enter}`,
	);
}

it("does not bring a deleted question back as unsent when its response was lost", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "An earlier answer" });
	serve(fake);
	loseNextResponse(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await ask("A question with a lost response");
	await screen.findByRole("button", { name: /^Retry \(/u });
	await userEvent.click(screen.getByRole("button", { name: "Conversation options" }));
	await userEvent.click(await screen.findByRole("menuitem", { name: "Delete this conversation" }));
	const dialog = await screen.findByRole("alertdialog", { name: "Delete this conversation?" });
	await userEvent.click(within(dialog).getByRole("button", { name: "Delete conversation" }));

	await waitFor(() => expect(screen.queryByText("An earlier answer")).toBeNull());
	expect(screen.queryByText("A question with a lost response")).toBeNull();
	expect(screen.queryByRole("button", { name: /^Retry \(/u })).toBeNull();
});

it("forgets every question typed before the conversation was deleted here: refused, lost and still on its way", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "An answer to delete meanwhile" });
	serve(fake);
	const held = deferred();
	// The newest handler answers first: the refusal, then the lost response, then the stalled request.
	server.use(
		http.post(
			"*/workspaces/acme/mentoring/conversations/:conversation/turns",
			async () => {
				await held.promise;
				return HttpResponse.error();
			},
			{ once: true },
		),
	);
	server.use(
		http.post(
			"*/workspaces/acme/mentoring/conversations/:conversation/turns",
			() => HttpResponse.error(),
			{ once: true },
		),
	);
	refuseNextQuestion();

	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await ask("A refused question");
	await screen.findByText(REFUSED);
	await ask("A lost question");
	await waitFor(() =>
		expect(screen.getAllByRole("button", { name: /^Retry \(/u })).toHaveLength(2),
	);
	await ask("A question on its way");
	await userEvent.click(screen.getByRole("button", { name: "Conversation options" }));
	await userEvent.click(await screen.findByRole("menuitem", { name: "Delete this conversation" }));
	const dialog = await screen.findByRole("alertdialog", { name: "Delete this conversation?" });
	await userEvent.click(within(dialog).getByRole("button", { name: "Delete conversation" }));
	await waitFor(() => expect(screen.queryByText("An answer to delete meanwhile")).toBeNull());

	// Nothing typed before the delete is shown, and the one still on its way keeps the page busy.
	for (const text of ["A refused question", "A lost question", "A question on its way"]) {
		expect(screen.queryByText(text)).toBeNull();
	}
	expect(screen.queryByRole("button", { name: /^Retry \(/u })).toBeNull();
	expect(queryClient.isMutating()).toBe(1);
	held.resolve();
	await waitFor(() => expect(queryClient.isMutating()).toBe(0));
	expect(screen.queryByText("A question on its way")).toBeNull();
	expect(screen.queryByRole("button", { name: /^Retry \(/u })).toBeNull();
});

it("does not show a deleted question as sending when its stored copy showed before its request ended", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "An answer beside a stalled request" });
	serve(fake);
	const held = deferred();
	server.use(
		http.post<PathParams, ConversationTurnRequest>(
			"*/workspaces/acme/mentoring/conversations/:conversation/turns",
			async ({ request }) => {
				const { text, requestId } = await request.json();
				fake.add({ kind: "USER", text, requestId });
				await held.promise;
				return HttpResponse.error();
			},
			{ once: true },
		),
	);

	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await ask("A question behind a stalled response");
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	// The stored copy is in the pages while the request is still on its way.
	await waitFor(() => expect(queryClient.isFetching()).toBe(0));
	await userEvent.click(screen.getByRole("button", { name: "Conversation options" }));
	await userEvent.click(await screen.findByRole("menuitem", { name: "Delete this conversation" }));
	const dialog = await screen.findByRole("alertdialog", { name: "Delete this conversation?" });
	await userEvent.click(within(dialog).getByRole("button", { name: "Delete conversation" }));

	await waitFor(() => expect(screen.queryByText("An answer beside a stalled request")).toBeNull());
	await waitFor(() => expect(queryClient.isFetching()).toBe(0));
	expect(screen.queryByText("A question behind a stalled response")).toBeNull();
	// The page is still busy: its request is open, though its words are not shown.
	expect(queryClient.isMutating()).toBe(1);
	held.resolve();
	// The request ended, so its failure had its chance to bring the words back.
	await waitFor(() => expect(queryClient.isMutating()).toBe(0));
	expect(screen.queryByText("A question behind a stalled response")).toBeNull();
	expect(screen.queryByRole("button", { name: /^Retry \(/u })).toBeNull();
});

it("forgets a failed send once its stored copy shows, so a delete elsewhere cannot bring it back", async () => {
	const fake = new ConversationFake();
	serve(fake);
	loseNextResponse(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await ask("A question stored despite the error");
	await screen.findByRole("button", { name: /^Retry \(/u });
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	// The stored copy takes the place of the unsent one.
	await waitFor(() => expect(screen.queryByRole("button", { name: /^Retry \(/u })).toBeNull());
	expect(screen.getAllByText("A question stored despite the error")).toHaveLength(1);

	fake.entries.length = 0;
	fake.scopeEpoch = 1;
	act(() => {
		stream.emit("snapshot", fake.conversation());
	});

	await waitFor(() => expect(screen.queryByText("A question stored despite the error")).toBeNull());
	expect(screen.queryByRole("button", { name: /^Retry \(/u })).toBeNull();
});

it("forgets an unsent question when the conversation is deleted somewhere else, though this page never saw it stored", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "An earlier answer" });
	serve(fake);
	loseNextResponse(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await ask("A question this page never saw stored");
	await screen.findByRole("button", { name: /^Retry \(/u });
	const stream = await liveStream();
	act(() => {
		stream.open();
	});

	// Another device deletes the conversation, which erased the question that this page did not know was stored.
	fake.entries.length = 0;
	fake.scopeEpoch = 1;
	act(() => {
		stream.emit("snapshot", fake.conversation());
	});

	await waitFor(() => expect(screen.queryByText("An earlier answer")).toBeNull());
	await waitFor(() => expect(screen.queryByRole("button", { name: /^Retry \(/u })).toBeNull());
	expect(screen.queryByText("A question this page never saw stored")).toBeNull();
});

it("lets a reply still on its way go with its thread when the conversation is deleted somewhere else", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "ANSWER", text: "A parent answer deleted elsewhere" });
	serve(fake);
	const held = deferred();
	server.use(
		http.post(
			"*/workspaces/acme/mentoring/conversations/:conversation/turns",
			async () => {
				await held.promise;
				return HttpResponse.json({ status: 404 }, { status: 404 });
			},
			{ once: true },
		),
	);

	const { queryClient } = renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await userEvent.type(
		await within(panel).findByRole("textbox", { name: "Reply in thread" }),
		"A reply on its way{Enter}",
	);
	await within(panel).findByText("A reply on its way");
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	await waitFor(() => expect(queryClient.isFetching()).toBe(0));

	fake.entries.length = 0;
	fake.scopeEpoch = 1;
	act(() => {
		stream.emit("snapshot", fake.conversation());
	});

	// The thread is gone, so the reply goes with it. Its request is still open, and the page is not idle.
	await within(panel).findByText("We could not find this thread");
	expect(screen.queryByText("A reply on its way")).toBeNull();
	expect(queryClient.isMutating()).toBe(1);
	held.resolve();
	await waitFor(() => expect(queryClient.isMutating()).toBe(0));
	expect(screen.queryByText("A reply on its way")).toBeNull();
	// Its failure is not kept for a thread that no longer exists.
	expect(
		queryClient.getMutationCache().findAll({ mutationKey: ["submitConversationTurn", "acme"] }),
	).toHaveLength(0);
});

/** The server refuses the next question, so it never stores it. */
function refuseNextQuestion() {
	server.use(
		http.post(
			"*/workspaces/acme/mentoring/conversations/:conversation/turns",
			() =>
				HttpResponse.json(
					{ status: 503, detail: "The server could not store this message." },
					{ status: 503 },
				),
			{ once: true },
		),
	);
}

const REFUSED = "Not sent. The server could not store this message.";

it("forgets a question the server refused when a newer scope arrives in another tab, though every message stays", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "An answer that stays" });
	serve(fake);
	refuseNextQuestion();

	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await ask("A question the server refused");
	await screen.findByText(REFUSED);
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	await waitFor(() => expect(queryClient.isFetching()).toBe(0));

	// Another tab removed one message, or the retention sweep removed old history: erasure wins over Retry.
	fake.scopeEpoch = 1;
	act(() => {
		stream.emit("snapshot", fake.conversation());
	});

	await waitFor(() => expect(screen.queryByText("A question the server refused")).toBeNull());
	expect(screen.queryByText(REFUSED)).toBeNull();
	expect(screen.queryByRole("button", { name: /^Retry \(/u })).toBeNull();
	screen.getByText("An answer that stays");
});

it("keeps a question asked after the newer scope, and its Retry works", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "An answer that stays" });
	serve(fake);

	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("An answer that stays", {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	await waitFor(() => expect(queryClient.isFetching()).toBe(0));
	fake.scopeEpoch = 1;
	act(() => {
		stream.emit("snapshot", fake.conversation());
	});
	await waitFor(() => expect(queryClient.isFetching()).toBe(0));

	refuseNextQuestion();
	await ask("A question after the newer scope");
	await screen.findByText(REFUSED);
	await userEvent.click(screen.getByRole("button", { name: /^Retry \(/u }));

	await waitFor(() => expect(screen.queryByText(REFUSED)).toBeNull());
	expect(screen.getAllByText("A question after the newer scope")).toHaveLength(1);
	expect(screen.queryByRole("button", { name: /^Retry \(/u })).toBeNull();
	expect(fake.submissions.map(({ text }) => text)).toStrictEqual([
		"A question after the newer scope",
	]);
});

it("keeps the conversation and says it was not deleted when the server refuses", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "ANSWER", text: "An answer that stays" });
	serve(fake);
	server.use(
		http.delete("*/workspaces/acme/mentoring/conversations/:conversation", () =>
			HttpResponse.json({ status: 503 }, { status: 503 }),
		),
	);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("An answer that stays", {}, ROUTE_RENDER_WAIT);
	await userEvent.click(screen.getByRole("button", { name: "Conversation options" }));
	await userEvent.click(await screen.findByRole("menuitem", { name: "Delete this conversation" }));
	const dialog = await screen.findByRole("alertdialog", { name: "Delete this conversation?" });
	await userEvent.click(within(dialog).getByRole("button", { name: "Delete conversation" }));

	await screen.findByText("We could not delete this conversation. Try again.");
	screen.getByText("An answer that stays");
});

it("clears a revoked partial on DELETE while an older read is still in flight", async () => {
	const fake = new ConversationFake();
	const turn = fake.addTurn({
		status: "RUNNING",
		scopeEpoch: 0,
		partial: { activity: "WRITING", stage: "Writing", text: "Private words in the partial" },
	});
	fake.add({ kind: "USER", text: "Remove my question", turnId: turn.id });
	serve(fake);
	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("Private words in the partial", {}, ROUTE_RENDER_WAIT);

	const stale = structuredClone(fake.conversation());
	const oldStarted = deferred();
	const releaseOld = deferred();
	const releaseNew = deferred();
	server.use(
		http.get(
			"*/workspaces/acme/mentoring/conversations/:conversation",
			async () => {
				oldStarted.resolve();
				await releaseOld.promise;
				return fake.read(stale, 0);
			},
			{ once: true },
		),
		http.get("*/workspaces/acme/mentoring/conversations/:conversation", async () => {
			await releaseNew.promise;
			return fake.read(fake.conversation());
		}),
	);
	const options = conversationOptions("acme");
	const oldRead = queryClient.query({ ...options, staleTime: 0 });
	await oldStarted.promise;
	try {
		await userEvent.click(screen.getByRole("button", { name: /^Delete message/u }));
		const dialog = await screen.findByRole("alertdialog", { name: "Delete this message?" });
		await userEvent.click(within(dialog).getByRole("button", { name: "Delete message" }));
		await screen.findByText("This message was deleted.");
		expect(screen.queryByText("Private words in the partial")).toBeNull();
		expect(queryClient.getQueryData(options.queryKey)).toMatchObject({ scopeEpoch: 1 });

		// The older read lands after the deletion, so it is read again in the current scope.
		await act(async () => {
			releaseOld.resolve();
			releaseNew.resolve();
			await oldRead;
		});
		expect(queryClient.getQueryData(options.queryKey)).toMatchObject({ scopeEpoch: 1 });
		expect(screen.queryByText("Private words in the partial")).toBeNull();
	} finally {
		releaseOld.resolve();
		releaseNew.resolve();
	}
});

it("reads the conversation again when a live turn shows a newer scope, so withdrawn words leave the screen", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "Words a removal withdrew" });
	fake.add({ kind: "USER", text: "A question that stays" });
	serve(fake);
	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("Words a removal withdrew", {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	// The snapshot's own reread lands first, so only the turn can remove the words below.
	await waitFor(() => expect(queryClient.isFetching()).toBe(0));

	// Somewhere else, a removal withdraws the first message and advances the scope.
	fake.entries.splice(0, 1);
	fake.scopeEpoch = 1;
	const turn = fake.addTurn({ status: "DONE", scopeEpoch: 1 });
	act(() => {
		stream.emit("turn", turn);
	});

	await waitFor(() => expect(screen.queryByText("Words a removal withdrew")).toBeNull());
	screen.getByText("A question that stays");
});

it("keeps the conversation usable beside a thread and follows Back to the previous reply link", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	const first = fake.add({ kind: "USER", text: "Which review?" });
	fake.add({ kind: "ANSWER", text: "The first one.", parentEntryId: first.id });
	const second = fake.add({ kind: "USER", text: "Which issue?" });
	fake.add({ kind: "ANSWER", text: "The second one.", parentEntryId: second.id });
	serve(fake);

	const { router } = renderRouteAtWithRouter("/w/acme/conversation");
	const [review, issue] = await screen.findAllByRole(
		"link",
		{ name: /^1 reply/u },
		ROUTE_RENDER_WAIT,
	);
	assert(review);
	assert(issue);
	await userEvent.click(review);
	const panel = await screen.findByRole("complementary", { name: "Thread" });
	await within(panel).findByText("The first one.");
	await waitFor(() =>
		expect(document.activeElement).toBe(within(panel).getByRole("heading", { name: "Thread" })),
	);
	const main = screen.getByRole("textbox", { name: "Message Hephaestus" });
	await userEvent.type(main, "Next question");
	expect(document.activeElement).toBe(main);
	expect(panel.isConnected).toBe(true);
	const [reply] = screen.getAllByRole("button", { name: /^Reply in thread /u });
	assert(reply);
	await userEvent.click(reply);
	expect(document.activeElement).toBe(
		within(panel).getByRole("textbox", { name: "Reply in thread" }),
	);
	await userEvent.click(issue);
	await screen.findByText("The second one.");
	expect(issue.getAttribute("aria-current")).toBe("page");
	expect(review.getAttribute("aria-current")).toBeNull();

	await act(async () => router.history.back());
	await screen.findByText("The first one.");
	expect(review.getAttribute("aria-current")).toBe("page");
	expect(issue.getAttribute("aria-current")).toBeNull();
	expect(main).toHaveProperty("value", "Next question");
});

it("opens Reply at the composer and a link to the same thread at the heading", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "USER", text: "Which review?" });
	fake.add({ kind: "ANSWER", text: "The first one.", parentEntryId: parent.id });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await userEvent.click(
		await screen.findByRole("button", { name: /^Reply in thread /u }, ROUTE_RENDER_WAIT),
	);
	const field = await screen.findByRole("textbox", { name: "Reply in thread" });
	await waitFor(() => expect(document.activeElement).toBe(field));
	await userEvent.type(field, "Why?");
	await userEvent.click(screen.getByRole("button", { name: "Close thread" }));
	await waitFor(() => expect(field.isConnected).toBe(false));

	await userEvent.click(screen.getByRole("link", { name: /^1 reply/u }));
	const heading = await screen.findByRole("heading", { name: "Thread" });
	await waitFor(() => expect(document.activeElement).toBe(heading));
	expect(screen.getByRole("textbox", { name: "Reply in thread" })).toHaveProperty("value", "Why?");
});

it("opens the thread named in the address and answers in it", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "ANSWER", text: "Three pull requests left the reason out." });
	fake.add({ kind: "USER", text: "Which ones?", parentEntryId: parent.id });
	serve(fake);

	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await within(panel).findByText("Which ones?");
	within(panel).getByText("Three pull requests left the reason out.");
	const summary = screen.getByRole("link", { name: /^1 reply/u });
	expect(summary.getAttribute("aria-current")).toBe("page");
	expect(summary.getAttribute("href")).toContain(`thread=${parent.id}`);

	await userEvent.type(
		within(panel).getByRole("textbox", { name: "Reply in thread" }),
		"Thanks{Enter}",
	);
	await waitFor(() =>
		expect(
			fake.submissions.map(({ text, parentEntryId }) => ({ text, parentEntryId })),
		).toStrictEqual([{ text: "Thanks", parentEntryId: parent.id }]),
	);
	await within(panel).findByText("Thanks");

	await userEvent.click(within(panel).getByRole("button", { name: "Close thread" }));
	await waitFor(() => expect(screen.queryByRole("complementary", { name: "Thread" })).toBeNull());
});

it("keeps a deleted message's thread to read and delete in, but offers no reply the server would refuse", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	// As the server keeps it: the message's words are gone, its thread stays.
	const parent = fake.add({ kind: "USER", text: "", deleted: true });
	fake.add({ kind: "ANSWER", text: "Here is what I would change.", parentEntryId: parent.id });
	const own = fake.add({
		kind: "USER",
		text: "A reply I want gone too.",
		parentEntryId: parent.id,
	});
	fake.add({
		kind: "USER",
		text: "A reply Hephaestus could not answer.",
		parentEntryId: parent.id,
		turnId: "a9000000-0000-4000-8000-000000000001",
		turnStatus: "FAILED",
		turnError: "Hephaestus took too long to answer.",
	});
	serve(fake);

	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await within(panel).findByText("A reply I want gone too.");
	within(panel).getByText("Here is what I would change.");
	within(panel).getByText("This message was deleted.");
	within(panel).getByText("Hephaestus took too long to answer.");
	// A deleted message's thread is not a thread the server does not know.
	expect(within(panel).queryByText("We could not find this thread")).toBeNull();
	// The server refuses every new reply to a deleted message, so nothing here asks for one.
	expect(within(panel).queryByRole("textbox", { name: "Reply in thread" })).toBeNull();
	expect(within(panel).queryByRole("button", { name: /^Try again \(/u })).toBeNull();
	expect(within(panel).queryByRole("button", { name: /^Reply in thread/u })).toBeNull();

	const deleteOwn = within(panel)
		.getAllByRole("button", { name: /^Delete message \(/u })
		.find(
			(button) => button.closest<HTMLElement>("[data-message-id]")?.dataset.messageId === own.id,
		);
	assert(deleteOwn);
	await userEvent.click(deleteOwn);
	await userEvent.click(await screen.findByRole("button", { name: "Delete message" }));
	await waitFor(() => expect(fake.deletes).toStrictEqual([own.id]));
	expect(fake.submissions).toStrictEqual([]);
});

it("says a thread is not found only when the server knows no such message", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation?thread=e9999999-0000-4000-8000-000000000000");
	const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await within(panel).findByText("We could not find this thread");
	expect(within(panel).queryByRole("textbox")).toBeNull();
});

it("says the thread is loading in its panel while the conversation beside it shows", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "USER", text: "How did my week go?" });
	const reply = fake.add({
		kind: "ANSWER",
		text: "Share blockers earlier.",
		parentEntryId: parent.id,
	});
	serve(fake);
	const held = deferred();
	server.use(
		http.get(
			"*/workspaces/acme/mentoring/entries/:entryId/thread",
			async () => {
				await held.promise;
				return fake.read({
					parent,
					conversationId: reply.conversationId,
					replies: { content: [reply] },
				});
			},
			{ once: true },
		),
	);

	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	try {
		const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
		await within(panel).findByText("Loading the thread…", {}, ROUTE_RENDER_WAIT);
		expect(within(panel).queryByText("Loading the conversation…")).toBeNull();

		held.resolve();
		await within(panel).findByText("Share blockers earlier.");
		expect(within(panel).queryByText("Loading the thread…")).toBeNull();
	} finally {
		held.resolve();
	}
});

it("shows a thread as a drawer until the page has measured room for it beside the conversation", async () => {
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "USER", text: "How did my week go?" });
	fake.add({ kind: "ANSWER", text: "Share blockers earlier.", parentEntryId: parent.id });
	serve(fake);

	// No measurement arrives, as before the browser lays the page out.
	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const drawer = await screen.findByRole("dialog", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await within(drawer).findByText("Share blockers earlier.");
	expect(screen.queryByRole("complementary", { name: "Thread" })).toBeNull();
});

it("disconnects the conversation layout observer when the page unmounts", async () => {
	const { observed } = giveRoom(ROOMY);
	serve(new ConversationFake("acme"));

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT);
	expect(observed.size).toBeGreaterThan(0);
	cleanup();
	expect(observed.size).toBe(0);
});

it("needs a wider region for the thread's column when the reader's browser shows larger text", async () => {
	// The same 952px region that holds both at 16px: at 20px the 26rem column is 520px, and the
	// 432px left over is less than the conversation's 24rem, 480px.
	const { resize } = giveRoom(952, 20);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "USER", text: "How did my week go?" });
	fake.add({ kind: "ANSWER", text: "Share blockers earlier.", parentEntryId: parent.id });
	serve(fake);

	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const drawer = await screen.findByRole("dialog", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await within(drawer).findByText("Share blockers earlier.");
	expect(screen.queryByRole("complementary", { name: "Thread" })).toBeNull();

	// 50rem at 20px is 1000px: a region that wide holds both again.
	resize(1000);
	await screen.findByRole("complementary", { name: "Thread" });
});

it("checks the thread layout again when the reader changes text size at the same width", async () => {
	const { resize } = giveRoom(952);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "USER", text: "How did my week go?" });
	fake.add({ kind: "ANSWER", text: "Share blockers earlier.", parentEntryId: parent.id });
	serve(fake);

	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);

	document.documentElement.style.fontSize = "20px";
	resize(952, 750);
	await screen.findByRole("dialog", { name: "Thread" }, ROUTE_RENDER_WAIT);
});

it("chooses the thread's column or drawer by the room the page measures, and keeps the reply being written", async () => {
	// 1000px windows: the open sidebar leaves this region 744px wide, the collapsed one 952px. A
	// 26rem column beside it would leave the conversation 328px, below its 24rem; 536px is enough.
	const { resize } = giveRoom(744);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "USER", text: "How did my week go?" });
	fake.add({ kind: "ANSWER", text: "Share blockers earlier.", parentEntryId: parent.id });
	serve(fake);

	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const drawer = await screen.findByRole("dialog", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await userEvent.type(
		await within(drawer).findByRole("textbox", { name: "Reply in thread" }),
		"Half a reply",
	);
	expect(screen.queryByRole("complementary", { name: "Thread" })).toBeNull();

	resize(952);
	const column = await screen.findByRole("complementary", { name: "Thread" });
	expect(within(column).getByRole("textbox", { name: "Reply in thread" })).toHaveProperty(
		"value",
		"Half a reply",
	);
	expect(
		within(column).getByRole("dialog", { name: "Thread" }).getAttribute("aria-modal"),
	).toBeNull();

	resize(744);
	const again = await screen.findByRole("dialog", { name: "Thread" });
	await expect(
		within(again).findByRole("textbox", { name: "Reply in thread" }),
	).resolves.toHaveProperty("value", "Half a reply");
	expect(fake.submissions).toStrictEqual([]);
});

it("closes a thread drawer before the address drops the thread, and gives focus back to the summary that opened it", async () => {
	// A 1000px window with the sidebar open: no room for the column, so the thread is a drawer.
	giveRoom(744);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "USER", text: "How did my week go?" });
	fake.add({ kind: "ANSWER", text: "Share blockers earlier.", parentEntryId: parent.id });
	serve(fake);

	const { router } = renderRouteAtWithRouter("/w/acme/conversation");
	const summary = await screen.findByRole("link", { name: /^1 reply/u }, ROUTE_RENDER_WAIT);
	await userEvent.click(summary);
	const drawer = await screen.findByRole("dialog", { name: "Thread" });
	await within(drawer).findByText("Share blockers earlier.");
	expect(router.state.location.href).toContain(`thread=${parent.id}`);

	await userEvent.click(within(drawer).getByRole("button", { name: "Close thread" }));
	await waitFor(() => {
		expect(screen.queryByRole("dialog", { name: "Thread" })).toBeNull();
		expect(router.state.location.href).not.toContain("thread=");
	});
	await waitFor(() => expect(document.activeElement).toBe(summary));
	expect(summary.getAttribute("aria-current")).toBeNull();
});

it("counts every reply above the open thread and on its message, from Slack and from the panel", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "USER", text: "How did my week go?" });
	fake.add({ kind: "ANSWER", text: "Share blockers earlier.", parentEntryId: parent.id });
	serve(fake);

	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await within(panel).findByText("1 reply");
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	const live = fake.add({
		kind: "ANSWER",
		surface: "TOOL",
		text: "A second reply from Slack.",
		parentEntryId: parent.id,
	});
	act(() => {
		stream.emit("entry", live);
	});
	await within(panel).findByText("2 replies");
	screen.getByRole("link", { name: /^2 replies/u });

	await userEvent.type(
		within(panel).getByRole("textbox", { name: "Reply in thread" }),
		"Mine{Enter}",
	);
	await within(panel).findByText("3 replies");
	screen.getByRole("link", { name: /^3 replies/u });
});

it("stops the live stream and shows why when the reader can no longer read the conversation, and opens it again once a read succeeds", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "Words the reader may no longer see" });
	serve(fake);
	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("Words the reader may no longer see", {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});

	// The reader loses access: the server closes the stream, and every read answers the uniform 404.
	server.use(
		http.get("*/workspaces/acme/mentoring/*", () =>
			HttpResponse.json({ status: 404 }, { status: 404 }),
		),
	);
	const streams = FakeEventSource.instances.length;
	vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"], shouldAdvanceTime: true });
	try {
		act(() => stream.fail());
		await screen.findByText("We could not load these messages");
		expect(screen.queryByText("Words the reader may no longer see")).toBeNull();
		// Past the longest reconnect backoff, jitter included: no stream opens again.
		await act(async () => vi.advanceTimersByTimeAsync(31_000));
		expect(FakeEventSource.instances).toHaveLength(streams);
	} finally {
		vi.useRealTimers();
	}

	// Access comes back, and a refetch reads the conversation again: the stream opens again.
	server.use(...fake.handlers());
	await act(async () => queryClient.refetchQueries());
	await screen.findByText("Words the reader may no longer see");
	await waitFor(() => expect(FakeEventSource.instances).toHaveLength(streams + 1));
});

it("reconnects the live stream and keeps the messages when the server is briefly busy", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "How did my week go?" });
	serve(fake);
	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("How did my week go?", {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});

	// A short write holds the workspace row: the stream fails, and the read answers 503, not 404 or 409.
	server.use(
		http.get("*/workspaces/acme/mentoring/conversations/:conversation", () =>
			HttpResponse.json({ status: 503 }, { status: 503 }),
		),
	);
	const streams = FakeEventSource.instances.length;
	vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"], shouldAdvanceTime: true });
	try {
		act(() => stream.fail());
		// Past the longest reconnect backoff, jitter included: the stream opens again.
		await act(async () => vi.advanceTimersByTimeAsync(31_000));
		expect(FakeEventSource.instances.length).toBeGreaterThan(streams);
	} finally {
		vi.useRealTimers();
	}
	screen.getByText("How did my week go?");
	expect(screen.queryByText("We could not load these messages")).toBeNull();
});

it("closes the live stream while the page is hidden, and reads back what landed meanwhile when it shows", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "Anything new?" });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("Anything new?", {}, ROUTE_RENDER_WAIT);
	const first = await liveStream();
	act(() => {
		first.open();
		first.emit("snapshot", fake.conversation());
	});

	const visibility = vi.spyOn(document, "visibilityState", "get").mockReturnValue("hidden");
	try {
		act(() => {
			document.dispatchEvent(new Event("visibilitychange"));
		});
		// A background tab holds no connection of its own.
		await waitFor(() => expect(first.closed).toBe(true));
		expect(FakeEventSource.latest()).toBeUndefined();

		fake.add({ kind: "ANSWER", text: "An answer that landed while the tab was hidden." });
		visibility.mockReturnValue("visible");
		act(() => {
			document.dispatchEvent(new Event("visibilitychange"));
		});
		const second = await liveStream();
		expect(second).not.toBe(first);
		act(() => {
			second.open();
			second.emit("snapshot", fake.conversation());
		});
		await screen.findByText("An answer that landed while the tab was hidden.");
	} finally {
		visibility.mockRestore();
	}
});

/** The open thread's reply field, once the thread shows. */
async function threadReplyField(): Promise<HTMLElement> {
	const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
	return within(panel).findByRole("textbox", { name: "Reply in thread" });
}

it("starts each thread fresh, and gives a thread back the reply the developer was writing there", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	const first = fake.add({ kind: "USER", text: "First question" });
	fake.add({ kind: "ANSWER", text: "First answer", parentEntryId: first.id });
	const second = fake.add({ kind: "USER", text: "Second question" });
	fake.add({ kind: "ANSWER", text: "Second answer", parentEntryId: second.id });
	serve(fake);

	const { router } = renderRouteAtWithRouter(`/w/acme/conversation?thread=${first.id}`);
	await userEvent.type(await threadReplyField(), "Half a reply to the first");

	await act(async () => {
		await router.navigate({
			to: "/w/$workspaceSlug/conversation",
			params: { workspaceSlug: "acme" },
			search: { thread: second.id },
		});
	});
	await screen.findByText("Second answer");
	await expect(threadReplyField()).resolves.toHaveProperty("value", "");

	await act(async () => {
		await router.navigate({
			to: "/w/$workspaceSlug/conversation",
			params: { workspaceSlug: "acme" },
			search: { thread: first.id },
		});
	});
	await screen.findByText("First answer");
	await expect(threadReplyField()).resolves.toHaveProperty("value", "Half a reply to the first");
});

it("shows what the live stream reports: Hephaestus's answer as it arrives and a message written in Slack", async () => {
	const fake = new ConversationFake();
	const question = fake.add({ kind: "USER", text: "How did my week go?" });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("How did my week go?", {}, ROUTE_RENDER_WAIT);
	const stream = FakeEventSource.latest();
	assert.isDefined(stream);
	expect(stream.url).toMatch(/\/workspaces\/acme\/mentoring\/conversations\/main\/events$/u);
	expect(stream.withCredentials).toBe(true);

	const turn = {
		id: "a9000000-0000-4000-8000-000000000001",
		conversationId: question.conversationId,
		requestId: "b9000000-0000-4000-8000-000000000001",
		surface: "APP",
		createdAt: "2026-10-09T09:10:00Z",
		attempt: 1,
		maxAttempts: 2,
		scopeEpoch: fake.scopeEpoch,
		position: fake.position + 1,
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
	await screen.findByText(streamedText("You opened two"));
	screen.getByRole("button", { name: "Stop answer" });

	act(() => {
		stream.emit("entry", {
			id: "e9000000-0000-4000-8000-000000000002",
			conversationId: question.conversationId,
			seq: question.seq + 1,
			position: fake.position + 2,
			kind: "ANSWER",
			surface: "APP",
			text: "You opened two pull requests this week.",
			turnId: turn.id,
			createdAt: "2026-10-09T09:10:05Z",
			deleted: false,
			links: [],
		});
		stream.emit("turn", {
			...turn,
			position: fake.position + 3,
			status: "DONE",
			finishedAt: "2026-10-09T09:10:06Z",
		});
		stream.emit("entry", {
			id: "e9000000-0000-4000-8000-000000000003",
			conversationId: question.conversationId,
			seq: question.seq + 2,
			position: fake.position + 4,
			kind: "USER",
			surface: "TOOL",
			text: "Asking from Slack now",
			createdAt: "2026-10-09T09:20:00Z",
			deleted: false,
			links: [],
		});
	});
	const answer = "You opened two pull requests this week.";
	await within(screen.getByRole("log")).findByText(answer);
	await within(screen.getByRole("status", { name: "Answer from Hephaestus" })).findByText(answer);
	const slackText = await screen.findByText("Asking from Slack now");
	const slackMessage = slackText.closest<HTMLElement>("[data-slot=message]");
	assert.isNotNull(slackMessage);
	within(slackMessage).getByText("Slack");
	// The finished turn leaves no status line and nothing to stop.
	expect(screen.queryByRole("button", { name: /^Stop answer/u })).toBeNull();
});

it("shows why a turn failed after Hephaestus wrote part of its answer, and asks the question again", async () => {
	const fake = new ConversationFake();
	const turn = fake.addTurn({ status: "RUNNING" });
	fake.add({ kind: "USER", text: "How did my week go?", turnId: turn.id });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("How did my week go?", {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	const partAnswer = fake.add({
		kind: "ANSWER",
		text: "You opened two pull requests and",
		turnId: turn.id,
	});
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
		stream.emit("entry", partAnswer);
		stream.emit("turn", {
			...turn,
			position: fake.position + 1,
			status: "FAILED",
			error: "The AI model stopped responding. Try again.",
			finishedAt: "2026-10-09T09:10:00Z",
		});
	});

	await screen.findByText("The AI model stopped responding. Try again.");
	await userEvent.click(screen.getByRole("button", { name: /^Try again \(/u }));
	await waitFor(() =>
		expect(fake.submissions.map(({ text }) => text)).toStrictEqual(["How did my week go?"]),
	);
});

it("reads the conversation again when a reconnect's snapshot is ahead of it", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "How did my week go?" });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("How did my week go?", {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	// Written while the stream was down, so no entry event carries it.
	fake.add({ kind: "ANSWER", text: "Written while you were away" });
	act(() => {
		stream.emit("snapshot", fake.conversation());
	});
	await screen.findByText("Written while you were away");
});

it("keeps every loaded message when a reconnect rereads the conversation after older pages were read", async () => {
	const fake = new ConversationFake("acme", { pageSize: 2 });
	fake.add({ kind: "USER", text: "The oldest question" });
	fake.add({ kind: "ANSWER", text: "A middle answer" });
	fake.add({ kind: "USER", text: "The newest question" });
	const reads = recordPageReads("/conversations/main/entries");
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("The newest question", {}, ROUTE_RENDER_WAIT);
	// The view starts at the start of the list in jsdom, so the older page is read at once.
	await screen.findByText("The oldest question");
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	// The connect's own snapshot rereads what is loaded.
	await waitFor(() => expect(reads).toStrictEqual([null, "2", null, "2"]));
	fake.add({ kind: "ANSWER", text: "Written while you were away" });
	act(() => {
		stream.emit("snapshot", fake.conversation());
	});

	await screen.findByText("Written while you were away");
	// The reread starts at the newest page and walks back as far as the developer had read.
	await waitFor(() => expect(reads).toStrictEqual([null, "2", null, "2", null, "3"]));
	for (const text of ["The oldest question", "A middle answer", "The newest question"]) {
		screen.getByText(text);
	}
	expect(screen.queryByRole("button", { name: "Show earlier messages" })).toBeNull();
});

it("keeps every loaded reply when a reconnect rereads a thread after older replies were read", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake("acme", { pageSize: 2 });
	const parent = fake.add({ kind: "USER", text: "How did my week go?" });
	fake.add({
		kind: "ANSWER",
		text: "Share blockers earlier next time.",
		parentEntryId: parent.id,
	});
	fake.add({ kind: "USER", text: "Why?", parentEntryId: parent.id });
	fake.add({ kind: "ANSWER", text: "They waited for review.", parentEntryId: parent.id });
	const reads = recordPageReads(`/entries/${parent.id}/thread`);
	serve(fake);

	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await within(panel).findByText("They waited for review.");
	// The view starts at the start of the list in jsdom, so the older page is read at once.
	await within(panel).findByText("Share blockers earlier next time.");
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	// The connect's own snapshot rereads what is loaded.
	await waitFor(() => expect(reads).toStrictEqual([null, "2", null, "2"]));
	fake.add({
		kind: "ANSWER",
		text: "Two pull requests waited a day.",
		parentEntryId: parent.id,
	});
	act(() => {
		stream.emit("snapshot", fake.conversation());
	});

	await within(panel).findByText("Two pull requests waited a day.");
	await waitFor(() => expect(reads).toStrictEqual([null, "2", null, "2", null, "3"]));
	for (const text of ["Share blockers earlier next time.", "Why?", "They waited for review."]) {
		within(panel).getByText(text);
	}
});

it("shows an edit and a deletion made while the stream was down, though no new message moved the newest seq", async () => {
	const fake = new ConversationFake();
	const question = fake.add({ kind: "USER", text: "Something I should not have pasted" });
	const answer = fake.add({ kind: "ANSWER", text: "The first wording of the answer" });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("The first wording of the answer", {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	// Written while the stream was down: Slack edited the answer and the developer deleted the question.
	answer.text = "The edited wording of the answer";
	question.deleted = true;
	question.text = "";
	act(() => {
		stream.emit("snapshot", fake.conversation());
	});

	await screen.findByText("The edited wording of the answer");
	await screen.findByText("This message was deleted.");
	expect(screen.queryByText("Something I should not have pasted")).toBeNull();
});

it("keeps a message that arrives live while a reconnect's reread is still answering", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "Before the reconnect" });
	serve(fake);

	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("Before the reconnect", {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	// The reread reads the ledger as it is now, and answers only once the test lets it.
	const answer = deferred();
	const readStarted = deferred();
	server.use(
		http.get(
			"*/workspaces/acme/mentoring/conversations/:conversation/entries",
			async () => {
				const page = {
					content: fake.entries.filter((entry) => entry.parentEntryId === undefined),
				};
				const captured = fake.read(page);
				readStarted.resolve();
				await answer.promise;
				return captured;
			},
			{ once: true },
		),
	);
	act(() => {
		stream.open();
		stream.emit("snapshot", fake.conversation());
	});
	await readStarted.promise;
	const live = fake.add({ kind: "ANSWER", text: "Arrived over the live stream" });
	act(() => {
		stream.emit("entry", live);
	});
	answer.resolve();

	await waitFor(() => expect(queryClient.isFetching()).toBe(0));
	await screen.findByText("Arrived over the live stream");
	screen.getByText("Before the reconnect");
});

it("shows no phantom turn when a send's answer lands after Hephaestus already answered, while a reconnect's reread is answering", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "Before the reconnect" });
	serve(fake);
	const postStarted = deferred();
	const postAnswer = deferred();
	server.use(
		http.post<PathParams, ConversationTurnRequest>(
			"*/workspaces/acme/mentoring/conversations/:conversation/turns",
			async ({ request }) => {
				const body = await request.json();
				const turn = fake.addTurn({ status: "QUEUED", requestId: body.requestId });
				const question = fake.add({
					kind: "USER",
					text: body.text,
					requestId: body.requestId,
					turnId: turn.id,
				});
				// The answer as the server wrote it at submit time.
				const submission = { turn: { ...turn }, question: { ...question } };
				// Hephaestus answers and the turn ends before the answer to the send reaches the browser.
				turn.status = "DONE";
				turn.position = fake.nextPosition();
				question.position = turn.position;
				turn.attempt = 1;
				question.turnStatus = "DONE";
				fake.add({ kind: "ANSWER", text: "Hephaestus's answer", turnId: turn.id });
				postStarted.resolve();
				await postAnswer.promise;
				return HttpResponse.json(submission);
			},
			{ once: true },
		),
	);

	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("Before the reconnect", {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	act(() => stream.open());
	await userEvent.type(screen.getByRole("textbox", { name: "Message Hephaestus" }), "Hello{Enter}");
	await postStarted.promise;

	// The reconnect's reread is held until the late answer to the send has landed.
	const pagesAnswer = deferred();
	const pagesStarted = deferred();
	server.use(
		http.get(
			"*/workspaces/acme/mentoring/conversations/:conversation/entries",
			async () => {
				const page = {
					content: fake.entries.filter((entry) => entry.parentEntryId === undefined),
				};
				const captured = fake.read(page);
				pagesStarted.resolve();
				await pagesAnswer.promise;
				return captured;
			},
			{ once: true },
		),
	);
	act(() => {
		stream.emit("snapshot", fake.conversation());
	});
	await pagesStarted.promise;
	postAnswer.resolve();
	await waitFor(() => expect(queryClient.isMutating()).toBe(0));
	pagesAnswer.resolve();

	await screen.findByText("Hephaestus's answer");
	await waitFor(() => expect(queryClient.isFetching()).toBe(0));
	expect(screen.queryByRole("button", { name: /^Stop/u })).toBeNull();
	expect(screen.queryByText(/^(?:Queued|Next in queue)$/u)).toBeNull();
	expect(screen.queryByText("Thinking…", { selector: "p" })).toBeNull();
});

it("says live updates are paused while the browser's own reconnects keep failing, and clears it once one opens", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "How did my week go?" });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("How did my week go?", {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	act(() => stream.open());
	act(() => stream.error());
	expect(screen.queryByText("Live updates paused. Reconnecting…")).toBeNull();
	act(() => stream.error());
	await screen.findByText("Live updates paused. Reconnecting…");
	act(() => stream.open());
	await waitFor(() => expect(screen.queryByText("Live updates paused. Reconnecting…")).toBeNull());
});

it("says in a thread drawer over the conversation that live updates are paused, and clears it once one opens", async () => {
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "USER", text: "How did my week go?" });
	fake.add({ kind: "ANSWER", text: "Share blockers earlier.", parentEntryId: parent.id });
	serve(fake);

	// No room is measured, so the thread is a drawer that covers the conversation and its notice.
	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const drawer = await screen.findByRole("dialog", { name: "Thread" }, ROUTE_RENDER_WAIT);
	await within(drawer).findByText("Share blockers earlier.");
	const stream = await liveStream();
	act(() => stream.open());
	act(() => stream.error());
	act(() => stream.error());
	await within(drawer).findByText("Live updates paused. Reconnecting…");
	act(() => stream.open());
	await waitFor(() =>
		expect(within(drawer).queryByText("Live updates paused. Reconnecting…")).toBeNull(),
	);
});

it("offers Retry in a linked thread when the conversation's state cannot be read, and shows the thread after it", async () => {
	giveRoom(ROOMY);
	const fake = new ConversationFake();
	const parent = fake.add({ kind: "USER", text: "How did my week go?" });
	fake.add({ kind: "ANSWER", text: "Share blockers earlier.", parentEntryId: parent.id });
	// A conversation past its first scope: the thread's read shows that scope while the state's fails.
	fake.scopeEpoch = 2;
	serve(fake);
	server.use(
		http.get("*/workspaces/acme/mentoring/conversations/:conversation", () =>
			HttpResponse.json({ status: 503 }, { status: 503 }),
		),
	);

	renderRouteAtWithRouter(`/w/acme/conversation?thread=${parent.id}`);
	const panel = await screen.findByRole("complementary", { name: "Thread" }, ROUTE_RENDER_WAIT);
	const retry = await within(panel).findByRole("button", { name: "Retry" });
	server.use(
		http.get("*/workspaces/acme/mentoring/conversations/:conversation", () =>
			fake.read(fake.conversation()),
		),
	);
	await userEvent.click(retry);
	await within(panel).findByText("Share blockers earlier.");
});

it("reads the conversation again when a live event cannot be read", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "How did my week go?" });
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("How did my week go?", {}, ROUTE_RENDER_WAIT);
	const stream = await liveStream();
	fake.add({ kind: "ANSWER", text: "An answer in a shape this tab does not know" });
	act(() => {
		stream.open();
		stream.emit("entry", { kind: "TOOL_RESULT" });
	});
	await screen.findByText("An answer in a shape this tab does not know");
});

it("links a problem and feedback Hephaestus showed to the developer's feedback on their work, as the server resolves it", async () => {
	const fake = new ConversationFake();
	fake.add({ kind: "USER", text: "What should I fix in my pull request?" });
	fake.add({
		kind: "ANSWER",
		text: "Two things stand out.",
		links: [
			{
				id: "d8000000-0000-4000-8000-000000000001",
				kind: "PROBLEM",
				available: true,
				itemUnavailable: false,
				text: "The description leaves out why the cache beats invalidating on write.",
				practiceSlug: "explain-decisions",
				itemId: 421,
			},
			{
				id: "f8000000-0000-4000-8000-000000000002",
				kind: "FEEDBACK",
				available: true,
				itemUnavailable: false,
				text: "Add one line on the trade-off before you merge.",
				itemId: 433,
			},
			{
				id: "d8000000-0000-4000-8000-000000000003",
				kind: "CHECK",
				available: true,
				itemUnavailable: false,
				text: "An earlier pull request explained its decision well.",
			},
		],
	});
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText(
		"An earlier pull request explained its decision well.",
		{},
		ROUTE_RENDER_WAIT,
	);
	expect(
		screen
			.getAllByRole("link", { name: "Your feedback on this work" })
			.map((link) => link.getAttribute("href")),
	).toStrictEqual(["/w/acme/work/items/421#feedback", "/w/acme/work/items/433#feedback"]);
});

it("shows a source the developer can no longer read as gone, with none of its former words or its link", async () => {
	const fake = new ConversationFake();
	const answer = fake.add({
		kind: "ANSWER",
		text: "One thing stands out.",
		links: [
			{
				id: "d8000000-0000-4000-8000-000000000005",
				kind: "PROBLEM",
				available: true,
				itemUnavailable: false,
				text: "The description leaves out why the cache beats invalidating on write.",
				practiceSlug: "explain-decisions",
				itemId: 421,
			},
		],
	});
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText(
		"The description leaves out why the cache beats invalidating on write.",
		{},
		ROUTE_RENDER_WAIT,
	);
	const stream = await liveStream();
	// The developer lost access to the work: the server now sends only the link's kind and id.
	answer.links = [
		{
			id: "d8000000-0000-4000-8000-000000000005",
			kind: "PROBLEM",
			available: false,
			itemUnavailable: false,
		},
	];
	act(() => {
		stream.open();
		stream.emit("entry", { kind: "TOOL_RESULT" });
	});

	await screen.findByText("This source is no longer available.");
	expect(
		screen.queryByText("The description leaves out why the cache beats invalidating on write."),
	).toBeNull();
	expect(screen.queryByRole("link", { name: "Your feedback on this work" })).toBeNull();
	screen.getByText("One thing stands out.");
});

it("nests Hephaestus's headings under the page's headings without skipping a level", async () => {
	const fake = new ConversationFake();
	fake.add({
		kind: "ANSWER",
		text: "## Why\n\nThe reviewer could not see the reason.",
	});
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByRole("heading", { name: "Why" }, ROUTE_RENDER_WAIT);

	const levels = screen
		.getAllByRole("heading")
		.map((heading) => ({ name: heading.textContent, level: Number(heading.tagName.slice(1)) }));
	expect(levels).toStrictEqual([
		{ name: "Mentoring", level: 1 },
		{ name: "Your conversation", level: 2 },
		{ name: "Why", level: 3 },
	]);
});

it("puts an example question into the composer of an empty conversation without sending it", async () => {
	const fake = new ConversationFake();
	serve(fake);

	renderRouteAtWithRouter("/w/acme/conversation");
	await userEvent.click(
		await screen.findByRole(
			"button",
			{ name: "Which practices apply in this workspace?" },
			ROUTE_RENDER_WAIT,
		),
	);

	const composer = await screen.findByRole("textbox", { name: "Message Hephaestus" });
	expect(composer).toHaveProperty("value", "Which practices apply in this workspace?");
	expect(document.activeElement).toBe(composer);
	expect(fake.submissions).toStrictEqual([]);
});

it("offers no example while the developer has unsent words, so an example never replaces them", async () => {
	serve(new ConversationFake());

	renderRouteAtWithRouter("/w/acme/conversation");
	const composer = await screen.findByRole(
		"textbox",
		{ name: "Message Hephaestus" },
		ROUTE_RENDER_WAIT,
	);
	await screen.findByRole("list", { name: "Example questions" });

	await userEvent.type(composer, "My own question");
	expect(screen.queryByRole("list", { name: "Example questions" })).toBeNull();

	await userEvent.clear(composer);
	await screen.findByRole("list", { name: "Example questions" });
});
it("keeps the stream, messages, sends and draft in the selected conversation", async () => {
	const room = "10000000-0000-4000-8000-000000000022";
	serve(new ConversationFake());
	const reads: string[] = [];
	server.events.on("request:start", ({ request }) => {
		reads.push(new URL(request.url).pathname.replace(/^.*\/mentoring\/conversations\//u, ""));
	});
	const { router } = renderRouteAtWithRouter(`/w/acme/conversation?conversation=${room}`);
	const composer = await screen.findByRole(
		"textbox",
		{ name: "Message Hephaestus" },
		ROUTE_RENDER_WAIT,
	);
	const stream = await liveStream();
	expect(stream.url).toContain(`/mentoring/conversations/${room}/events`);
	await userEvent.type(composer, "Check the tests{Enter}");
	await waitFor(() =>
		expect(reads).toStrictEqual(expect.arrayContaining([room, `${room}/entries`, `${room}/turns`])),
	);
	await userEvent.type(composer, "Unsent draft");
	await act(async () => {
		await router.navigate({
			to: "/w/$workspaceSlug/conversation",
			params: { workspaceSlug: "acme" },
			search: {},
		});
	});
	await waitFor(() =>
		expect(screen.getByRole("textbox", { name: "Message Hephaestus" })).toHaveProperty("value", ""),
	);
	expect(stream.closed).toBe(true);
});

it("keeps unavailable sources out of the links and separates failed reads from opened sources", async () => {
	const fake = new ConversationFake("acme");
	fake.add({
		kind: "ANSWER",
		text: "Look at your review.",
		used: {
			recorded: true,
			cited: true,
			refs: [
				{ kind: "GOAL", available: true },
				{ kind: "WORK_ITEM", available: false },
				{ kind: "GOAL", available: false },
				{ kind: "FUTURE_SOURCE", available: true },
			],
			read: [
				{ kind: "FILES", count: 2 },
				{ kind: "CONVERSATION_SEARCH", count: 1 },
			],
			couldNotCheck: [
				{ kind: "REPOSITORY", count: 1 },
				{ kind: "FUTURE_SOURCE", count: 1 },
			],
		},
	});
	serve(fake);
	renderRouteAtWithRouter("/w/acme/conversation");
	await userEvent.click(
		await screen.findByRole("button", { name: /What Hephaestus used/u }, ROUTE_RENDER_WAIT),
	);
	const sources = within(await screen.findByRole("region", { name: "Sources" }));
	expect(sources.getAllByRole("link").map((link) => link.getAttribute("href"))).toStrictEqual([
		"/goals",
	]);
	expect(sources.getAllByRole("listitem").map((row) => row.textContent)).toStrictEqual([
		"Your goal",
		"A version of your work, no longer available",
		"A goal that you have since deleted",
		"A source",
	]);
	const read = within(screen.getByRole("region", { name: "Read" }));
	read.getByText("2 files");
	read.getByText("A search of earlier messages");
	const failed = within(screen.getByRole("region", { name: "Could not check" }));
	failed.getByText("One repository");
	failed.getByText("Other sources");
	expect(read.queryByText("One repository")).toBeNull();
});

it.each([
	[true, "Hephaestus opened nothing beyond this conversation."],
	[false, "Hephaestus did not record what this answer used."],
] as const)(
	"distinguishes an empty source list from a missing record when recorded is %s",
	async (recorded, message) => {
		const fake = new ConversationFake("acme");
		fake.add({
			kind: "ANSWER",
			text: "No further context.",
			used: { recorded, cited: false, refs: [], read: [], couldNotCheck: [] },
		});
		serve(fake);
		renderRouteAtWithRouter("/w/acme/conversation");
		await userEvent.click(
			await screen.findByRole("button", { name: /What Hephaestus used/u }, ROUTE_RENDER_WAIT),
		);
		await screen.findByText(message);
		expect(screen.queryByRole("region", { name: "Sources" })).toBeNull();
	},
);
