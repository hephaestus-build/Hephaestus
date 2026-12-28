import assert from "node:assert/strict";
import test from "node:test";
// oxlint-disable-next-line no-restricted-imports -- how long a step takes is the behavior under test: the loop sizes its room from it
import { setTimeout as sleep } from "node:timers/promises";

import { composeReview, type Session } from "../../../main/resources/agent/review-composer.ts";

const session: Session = {
	destination: "ON_WORK",
	model: {
		protocol: "openai-completions",
		modelId: "model",
		reasoningEffort: null,
		maxOutputTokens: 256,
		temperature: null,
	},
	system: "Compose.",
	input: "Review this work.",
	tools: [],
	finish: "Decide.",
	nudge: "Use tools.",
	accepted: false,
	fits: true,
	calls: 12,
	publicationContext: "v1:1:history",
};

/** A gateway whose routes answer by path, and that keeps the paths it was called on. */
function gateway(answer: (path: string) => Response | Promise<Response>) {
	const paths: string[] = [];
	const fetch: typeof globalThis.fetch = async (input) => {
		const path = new URL(input instanceof Request ? input.url : input).pathname;
		paths.push(path);
		return answer(path);
	};
	return { paths, fetch };
}

const json = (body: unknown) => Response.json(body);
const next = json.bind(null, {
	session,
	unavailable: null,
	deadline: new Date(Date.now() + 60_000).toISOString(),
	lastAttempt: false,
});

void test("a run that loses its lease stops at once and closes nothing", async () => {
	const { paths, fetch } = gateway((path) => {
		if (path.endsWith("/next")) {
			return next();
		}
		if (path.endsWith("/chat/completions")) {
			return json({
				choices: [{ message: { role: "assistant", content: null, tool_calls: [toolCall()] } }],
			});
		}
		return new Response(null, { status: 409 });
	});

	const outcome = await composeReview({
		compositionUrl: "http://gateway/composition",
		proxyUrl: "http://gateway/llm",
		headers: {},
		fetch,
	});

	assert.deepEqual(outcome, { leaseLost: true });
	assert.deepEqual(paths, [
		"/composition/next",
		"/llm/chat/completions",
		"/composition/tools/check_package",
	]);
});

void test("a call refused because board reviews are off stops the run as a lost lease, with no cause of its own", async () => {
	const { paths, fetch } = gateway((path) =>
		path.endsWith("/next")
			? next()
			: new Response("This attempt no longer holds its lease.", {
					status: 409,
					headers: { "Hephaestus-Proxy-Refusal": "BOARD_REVIEWS_OFF" },
				}),
	);

	const outcome = await composeReview({
		compositionUrl: "http://gateway/composition",
		proxyUrl: "http://gateway/llm",
		headers: {},
		fetch,
	});

	assert.deepEqual(outcome, { leaseLost: true });
	assert.deepEqual(paths, ["/composition/next", "/llm/chat/completions"]);
});

void test("a call after the inputs went stops the review with that cause, and a session composes no more", async () => {
	let sessions = 0;
	let modelCalls = 0;
	const { paths, fetch } = gateway((path) => {
		if (path.endsWith("/next")) {
			sessions += 1;
			return sessions === 1
				? next()
				: json({
						session: null,
						unavailable: "INPUTS_GONE",
						deadline: new Date(Date.now() + 60_000).toISOString(),
						lastAttempt: false,
					});
		}
		if (path.endsWith("/chat/completions")) {
			modelCalls += 1;
			return modelCalls === 1
				? json({
						choices: [{ message: { role: "assistant", content: null, tool_calls: [toolCall()] } }],
					})
				: new Response("The inputs of this review can no longer be used.", {
						status: 410,
						headers: { "Hephaestus-Proxy-Refusal": "INPUTS_GONE" },
					});
		}
		if (path.endsWith("/tools/check_package")) {
			return json({ text: "checked", published: false, ending: null, stop: null });
		}
		return path.endsWith("/close") ? json({ handedOn: null }) : new Response(null, { status: 204 });
	});
	const stops: unknown[] = [];

	await compose(async (input, init) => {
		const request = new Request(input, init);
		if (request.url.endsWith("/stop")) {
			stops.push(await request.json());
		}
		return fetch(input, init);
	});

	assert.deepEqual(stops, [{ reason: "INPUTS_GONE" }]);
	assert.deepEqual(paths, [
		"/composition/next",
		"/llm/chat/completions",
		"/composition/tools/check_package",
		"/llm/chat/completions",
		"/composition/stop",
		"/composition/next",
		"/composition/close",
	]);
});

void test("a run the driver aborts stops at its next await and closes nothing", async () => {
	const driver = new AbortController();
	const { paths, fetch } = gateway((path) => {
		if (path.endsWith("/next")) {
			return next();
		}
		// The driver stops the run while the model answers.
		driver.abort();
		throw new DOMException("aborted", "AbortError");
	});

	const outcome = await composeReview({
		compositionUrl: "http://gateway/composition",
		proxyUrl: "http://gateway/llm",
		headers: {},
		fetch,
		signal: driver.signal,
	});

	assert.deepEqual(outcome, { leaseLost: true });
	assert.deepEqual(paths, ["/composition/next", "/llm/chat/completions"]);
});

function toolCall() {
	return { id: "call-1", type: "function", function: { name: "check_package", arguments: "{}" } };
}

void test("a provider failure is sent once when the gateway turns retries off", async () => {
	let modelCalls = 0;
	const { fetch } = gateway((path) => {
		if (path.endsWith("/next")) {
			return next();
		}
		if (path.endsWith("/chat/completions")) {
			modelCalls += 1;
			return new Response(null, { status: 503 });
		}
		return json({});
	});

	const outcome = await composeReview({
		compositionUrl: "http://gateway/composition",
		proxyUrl: "http://gateway/llm",
		headers: {},
		fetch,
		retryPauseMs: 0,
		retryProviderFailures: false,
	});

	assert.equal(modelCalls, 1);
	assert.equal(outcome.leaseLost, false);
});

void test("a provider failure is sent again by default", async () => {
	let modelCalls = 0;
	const { fetch } = gateway((path) => {
		if (path.endsWith("/next")) {
			return next();
		}
		if (path.endsWith("/chat/completions")) {
			modelCalls += 1;
			return new Response(null, { status: 503 });
		}
		return json({});
	});

	await composeReview({
		compositionUrl: "http://gateway/composition",
		proxyUrl: "http://gateway/llm",
		headers: {},
		fetch,
		retryPauseMs: 0,
	});

	assert.ok(modelCalls > 1, String(modelCalls));
});

void test("a composition starts no step that its longest step so far cannot finish before the deadline", async () => {
	let deadline = 0;
	const { paths, fetch } = gateway(async (path) => {
		if (path.endsWith("/next")) {
			await sleep(400);
			deadline = Date.now() + 1000;
			return json({
				session,
				unavailable: null,
				deadline: new Date(deadline).toISOString(),
				lastAttempt: false,
			});
		}
		if (path.endsWith("/chat/completions")) {
			return json({
				choices: [{ message: { role: "assistant", content: null, tool_calls: [toolCall()] } }],
			});
		}
		if (path.endsWith("/tools/check_package")) {
			await sleep(700);
			return json({ text: "checked", published: false, ending: null, stop: null });
		}
		if (path.endsWith("/close")) {
			return json({ handedOn: "DEADLINE" });
		}
		return new Response(null, { status: 204 });
	});

	const outcome = await composeReview({
		compositionUrl: "http://gateway/composition",
		proxyUrl: "http://gateway/llm",
		headers: {},
		fetch,
	});

	// The check took 700 ms and left less than that: the next model call could overrun the deadline, so the run
	// closes now, inside its close window, and hands the composition on.
	assert.ok(Date.now() < deadline, "the close started before the deadline");
	assert.deepEqual(outcome, { leaseLost: false, handedOn: "DEADLINE", failure: null });
	assert.deepEqual(paths, [
		"/composition/next",
		"/llm/chat/completions",
		"/composition/tools/check_package",
		"/composition/stop",
		"/composition/close",
	]);
});

/** A gateway whose first session ends 1000 ms after a 400 ms read, so a step of 700 ms leaves no room for another. */
function slowGateway(first: Session, tools: (name: string) => Response | Promise<Response>) {
	return gateway(async (path) => {
		if (path.endsWith("/next")) {
			await sleep(400);
			return json({
				session: first,
				unavailable: null,
				deadline: new Date(Date.now() + 1000).toISOString(),
				lastAttempt: false,
			});
		}
		if (path.endsWith("/chat/completions")) {
			return json({
				choices: [
					{
						message: {
							role: "assistant",
							content: null,
							tool_calls: [toolCall(), { ...toolCall(), id: "call-2" }],
						},
					},
				],
			});
		}
		if (path.includes("/tools/")) {
			return tools(path.slice(path.lastIndexOf("/") + 1));
		}
		if (path.endsWith("/close")) {
			return json({ handedOn: "DEADLINE" });
		}
		return new Response(null, { status: 204 });
	});
}

const compose = async (fetch: typeof globalThis.fetch) =>
	composeReview({
		compositionUrl: "http://gateway/composition",
		proxyUrl: "http://gateway/llm",
		headers: {},
		fetch,
	});

void test("a reply's second call does not start when the first left no room for it", async () => {
	const { paths, fetch } = slowGateway(session, async () => {
		await sleep(700);
		return json({ text: "checked", published: false, ending: null, stop: null });
	});

	await compose(fetch);

	assert.deepEqual(paths, [
		"/composition/next",
		"/llm/chat/completions",
		"/composition/tools/check_package",
		"/composition/stop",
		"/composition/close",
	]);
});

void test("a private session that leaves no room ends the loop without reading the next session", async () => {
	const { paths, fetch } = slowGateway({ ...session, destination: "PRACTICE_PAGE" }, async () => {
		await sleep(700);
		return json({ text: "checked", published: false, ending: null, stop: null });
	});

	await compose(fetch);

	assert.deepEqual(paths, [
		"/composition/next",
		"/llm/chat/completions",
		"/composition/tools/check_package",
		"/composition/close",
	]);
});

void test("a review on the work that leaves no room closes without reading the private session", async () => {
	const { paths, fetch } = slowGateway(session, async () => {
		await sleep(700);
		return json({ text: "published", published: true, ending: "STORED", stop: null });
	});

	await compose(fetch);

	assert.deepEqual(paths, [
		"/composition/next",
		"/llm/chat/completions",
		"/composition/tools/check_package",
		"/composition/close",
	]);
});

for (const failure of [true, false]) {
	void test(`a second person gets eight calls after the first person's ${failure ? "provider failure" : "limit"}`, async () => {
		const scopes = ["a".repeat(64), "b".repeat(64)] as const;
		const calls = [0, 0];
		const requests: unknown[] = [];
		const tools: unknown[] = [];
		let close: unknown;
		let current = -1;
		const outcome = await composeReview({
			compositionUrl: "http://gateway/composition",
			proxyUrl: "http://gateway/llm",
			headers: {},
			retryProviderFailures: false,
			fetch: async (input, init) => {
				const request = new Request(input, init);
				if (request.url.endsWith("/next")) {
					requests.push(await request.json());
					current += 1;
					const scope = scopes[current];
					if (scope === undefined) {
						return new Response(null, { status: 204 });
					}
					return json({
						session: { ...session, destination: "CONVERSATION", scope },
						sessionId: String(current).repeat(64),
						deadline: new Date(Date.now() + 60_000).toISOString(),
						lastAttempt: false,
					});
				}
				if (request.url.endsWith("/chat/completions")) {
					calls[current] = (calls[current] ?? 0) + 1;
					if (failure && current === 0) {
						return new Response(null, { status: 503 });
					}
					return json({
						choices: [{ message: { role: "assistant", content: null, tool_calls: [toolCall()] } }],
					});
				}
				if (request.url.endsWith("/tools/check_package")) {
					tools.push(await request.json());
					return json({ text: "checked", published: false, ending: null, stop: null });
				}
				close = await request.json();
				return json({ handedOn: failure ? "PROVIDER" : null });
			},
		});
		assert.deepEqual(outcome, {
			leaseLost: false,
			handedOn: failure ? "PROVIDER" : null,
			failure: null,
		});
		assert.deepEqual(calls, [failure ? 1 : 12, 8]);
		assert.deepEqual(requests.at(-1), {
			finished: [],
			finishedSessions: scopes.map((scope) => `${scope}/CONVERSATION`),
		});
		assert.partialDeepStrictEqual(tools.at(-1), { scope: scopes[1], sessionId: "1".repeat(64) });
		assert.deepEqual(close, {
			stops: {},
			sessionStops: {
				[`${scopes[0]}/CONVERSATION`]: failure ? "PROVIDER" : "STEP_LIMIT",
				[`${scopes[1]}/CONVERSATION`]: "STEP_LIMIT",
			},
		});
	});
}

void test("a keyless private session from an older server stays keyless", async () => {
	let reads = 0;
	let close: unknown;
	await compose(async (input, init) => {
		const request = new Request(input, init);
		if (request.url.endsWith("/next")) {
			reads += 1;
			return reads === 1
				? json({
						session: { ...session, destination: "CONVERSATION", fits: false },
						deadline: new Date(Date.now() + 60_000).toISOString(),
						lastAttempt: false,
					})
				: new Response(null, { status: 204 });
		}
		close = await request.json();
		return json({ handedOn: null });
	});
	assert.deepEqual(close, {
		stops: { CONVERSATION: "CONTEXT_WINDOW" },
	});
});

for (const [scenario, review, pageCalls, contextWindow] of [
	["a provider failure that spends the allowance on the page", "none", 12],
	["a failed public review on the last attempt", "failed", 12],
	["a provider failure after publishing the review", "published", 12],
	["a page failure followed by two undecided conversation calls", "none", 10],
	["a completed review with no calls left", "complete", 12],
	["a page failure followed by a conversation that does not fit", "none", 10, "conversation"],
	["a failed review followed by a final page stop on the last call", "failed", 1, "page"],
] as const) {
	for (const scope of [undefined, "c".repeat(64)]) {
		void test(`${scenario} closes the ${scope === undefined ? "keyless" : "scoped"} sessions with their own cause`, async () => {
			const lastAttempt = review === "failed";
			const reviewCalls = contextWindow === "page" ? 11 : 12;
			const completed = review === "complete";
			const published = completed || review === "published";
			const other = "d".repeat(64);
			const sessions = [
				...(review === "none"
					? []
					: [{ destination: "ON_WORK", scope: undefined, calls: reviewCalls }]),
				{ destination: "PRACTICE_PAGE", scope, calls: pageCalls },
				{ destination: "CONVERSATION", scope, calls: 12, fits: contextWindow !== "conversation" },
				...(scope === undefined ? [] : [{ destination: "CONVERSATION", scope: other, calls: 8 }]),
			];
			let active: (typeof sessions)[number] | undefined;
			const calls: number[] = [];
			let close: unknown;
			const outcome = await composeReview({
				compositionUrl: "http://gateway/composition",
				proxyUrl: "http://gateway/llm",
				headers: {},
				retryPauseMs: 0,
				fetch: async (input, init) => {
					const request = new Request(input, init);
					if (request.url.endsWith("/next")) {
						active = sessions.shift();
						if (!active) {
							return new Response(null, { status: 204 });
						}
						calls.push(0);
						return json({
							session: { ...session, ...active },
							sessionId: active.scope === undefined ? undefined : String(calls.length).repeat(64),
							deadline: new Date(Date.now() + 60_000).toISOString(),
							lastAttempt,
						});
					}
					if (request.url.endsWith("/chat/completions")) {
						const count = (calls.at(-1) ?? 0) + 1;
						calls[calls.length - 1] = count;
						const publish = active?.destination === "ON_WORK" && published && count === 1;
						const finalPage = contextWindow === "page" && active?.destination === "PRACTICE_PAGE";
						if (!publish && !completed && !finalPage && active?.destination !== "CONVERSATION") {
							return new Response(null, { status: 503 });
						}
						const call = toolCall();
						if (publish) {
							call.function.name = "publish_package";
						}
						const toolCalls = completed && count === 12 ? [] : [call];
						return json({
							choices: [{ message: { role: "assistant", content: null, tool_calls: toolCalls } }],
						});
					}
					if (request.url.includes("/tools/")) {
						return json({
							text: "checked",
							published: request.url.endsWith("/publish_package"),
							ending: null,
							stop:
								contextWindow === "page" && active?.destination === "PRACTICE_PAGE"
									? "CONTEXT_WINDOW"
									: null,
						});
					}
					if (request.url.endsWith("/stop")) {
						return new Response(null, { status: 204 });
					}
					close = await request.json();
					return json({ handedOn: null });
				},
			});
			assert.deepEqual(outcome, { leaseLost: false, handedOn: null, failure: null });
			const expected =
				review === "none"
					? [pageCalls, contextWindow === "conversation" ? 0 : 12 - pageCalls]
					: [reviewCalls, 12 - reviewCalls, 0];
			const cause = completed ? "STEP_LIMIT" : "PROVIDER";
			const page = contextWindow === "page" ? "CONTEXT_WINDOW" : cause;
			const conversation = contextWindow === "conversation" ? "CONTEXT_WINDOW" : cause;
			const stops = lastAttempt ? { ON_WORK: "PROVIDER" } : {};
			if (scope === undefined) {
				assert.deepEqual(close, {
					stops: { ...stops, PRACTICE_PAGE: page, CONVERSATION: conversation },
				});
			} else {
				expected.push(8);
				assert.deepEqual(close, {
					stops,
					sessionStops: {
						[`${scope}/PRACTICE_PAGE`]: page,
						[`${scope}/CONVERSATION`]: conversation,
						[`${other}/CONVERSATION`]: "STEP_LIMIT",
					},
				});
			}
			assert.deepEqual(calls, expected);
		});
	}
}
