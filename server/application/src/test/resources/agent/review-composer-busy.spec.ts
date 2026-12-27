import assert from "node:assert/strict";
import { test } from "node:test";

import type { Session } from "../../../main/resources/agent/review-composer-gateway.ts";

await import("./short-waits.ts");
const { composeReview } = await import("../../../main/resources/agent/review-composer.ts");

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
	// One model call: a busy answer that counted as a call would leave none.
	calls: 1,
	publicationContext: "v1:1:history",
};

/** Composes one review whose gateway is busy for the first model requests, and keeps what the server heard. */
async function compose(busyAnswers: number, deadlineMs: number) {
	const deadline = new Date(Date.now() + deadlineMs).toISOString();
	const paths: string[] = [];
	const stops: unknown[] = [];
	let sessions = 0;
	let requests = 0;
	await composeReview({
		compositionUrl: "http://gateway/composition",
		proxyUrl: "http://gateway/llm",
		headers: {},
		fetch: async (input, init) => {
			const request = new Request(input, init);
			const path = new URL(request.url).pathname;
			paths.push(path);
			if (path.endsWith("/next")) {
				sessions += 1;
				return Response.json({
					session: sessions === 1 ? session : null,
					unavailable: null,
					deadline,
					lastAttempt: false,
				});
			}
			if (path.endsWith("/chat/completions")) {
				requests += 1;
				if (requests <= busyAnswers) {
					return new Response("Ask again.", {
						status: 503,
						headers: { "Hephaestus-Proxy-Refusal": "CONTEXT_BUSY" },
					});
				}
				const call = {
					id: "call-1",
					type: "function",
					function: { name: "publish_package", arguments: "{}" },
				};
				return Response.json({
					choices: [{ message: { role: "assistant", content: null, tool_calls: [call] } }],
				});
			}
			if (path.endsWith("/tools/publish_package")) {
				return Response.json({ text: "stored", published: true, ending: "STORED", stop: null });
			}
			if (path.endsWith("/stop")) {
				stops.push(await request.json());
			}
			return path.endsWith("/close")
				? Response.json({ handedOn: null })
				: new Response(null, { status: 204 });
		},
	});
	return { paths, stops, requests };
}

await test("a busy gateway uses no model call of the composition and is no provider failure", async () => {
	const { paths, stops, requests } = await compose(2, 60_000);

	assert.equal(requests, 3);
	assert.ok(paths.includes("/composition/tools/publish_package"));
	assert.deepEqual(stops, []);
});

await test("a gateway that is busy until the deadline stops the composition for its deadline", async () => {
	const { paths, stops, requests } = await compose(Number.POSITIVE_INFINITY, 300);

	assert.ok(requests > 1);
	assert.deepEqual(stops, [{ reason: "DEADLINE" }]);
	assert.equal(paths.at(-1), "/composition/close");
});

await test("the wait for a busy gateway does not count as a long step", async () => {
	// Five short waits take 0.6 of the 1 seconds: a step that long would leave no room for the next one.
	const { paths } = await compose(5, 1000);

	assert.ok(paths.includes("/composition/tools/publish_package"));
});
