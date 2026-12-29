import assert from "node:assert/strict";
import { once } from "node:events";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { test, type TestContext } from "node:test";

import type { RunContext } from "../../../main/resources/agent/driver.ts";
import { WorkspaceUnpreparedError } from "../../../main/resources/agent/gateway-init.ts";
import { reviewKind } from "../../../main/resources/agent/review-kind.ts";
import { reviewServer } from "../../../main/resources/agent/review-server.ts";
import { AwayError } from "../../../main/resources/agent/work/practice-scripts/host/contract.ts";

function context(url: string): RunContext {
	return {
		assignment: {
			runId: "run",
			kind: "REVIEW",
			epoch: 2,
			leasedUntil: Date.now() + 30_000,
			deadline: null,
		},
		gateway: {
			url,
			headers: {
				authorization: "Bearer token-fixture",
				"x-agent-run": "run",
				"x-agent-epoch": "2",
			},
		},
		signal: new AbortController().signal,
	};
}

async function folder(t: TestContext, deadline = Date.now() + 30_000) {
	const root = await mkdtemp(path.join(tmpdir(), "review-kind-"));
	t.after(async () => rm(root, { force: true, recursive: true }));
	await writeFile(
		path.join(root, "review.json"),
		JSON.stringify({
			kind: "scm.issue",
			name: "Test issue",
			item: {},
			scope: "ITEM",
			trial: false,
			practices: [],
			people: [],
			budget: null,
			workflows: {},
			review: {
				digest: "a".repeat(64),
				files: { "workflow.ts": "export default () => undefined;" },
			},
			feedback: {
				enabled: true,
				measuring: false,
				code: "export default () => undefined;",
				style: "Style",
				work: "Work",
				page: "Page",
			},
			deadline,
			models: { strong: { id: "fixture", contextTokens: 32_768, efforts: [] }, quick: null },
			limits: {
				agentsAtOnce: 4,
				calls: 1000,
				modelCallsOfAgent: 40,
				answerBytes: 131_072,
			},
		}),
	);
	// Production Git captures record the checkout head alongside the immutable file inventory.
	await writeFile(
		path.join(root, "INDEX.json"),
		JSON.stringify({
			sources: [],
			files: [{ kind: "scm.repository.tree", file: { path: "repos/reviewed/.git/HEAD" } }],
		}),
	);
	return root;
}

void test("an expired work deadline ends the review while the lease is still valid", async (t) => {
	const kind = reviewKind({
		prepare: async () => undefined,
		folder: await folder(t, Date.now() - 1),
	});
	assert.deepEqual(await kind(context("http://unused")), {
		leaseLost: false,
		outcome: "handed_on",
		cause: "DEADLINE",
	});
});

void test("an unreadable captured workspace is a preparation failure", async () => {
	const kind = reviewKind({
		prepare: async () => {
			throw new WorkspaceUnpreparedError();
		},
	});
	assert.deepEqual(await kind(context("http://unused")), {
		leaseLost: false,
		outcome: "handed_on",
		cause: "NOT_CAPTURED",
	});
});

void test("the host reads the capture and finalizes an empty review once", async (t) => {
	const root = await folder(t);
	const requests: (string | undefined)[] = [];
	const server = createServer((request, response) => {
		requests.push(request.url);
		assert.equal(request.headers.authorization, "Bearer token-fixture");
		assert.equal(request.headers["x-agent-epoch"], "2");
		response.writeHead(204).end();
	});
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	t.after(() => {
		server.closeAllConnections();
		server.close();
	});
	const address = server.address();
	assert.ok(address !== null && typeof address !== "string");
	const kind = reviewKind({
		prepare: async () => undefined,
		folder: root,
		runHost: async (input, outside) => {
			assert.equal(input.name, "Test issue");
			assert.equal(outside.folder, root);
			await outside.server.finish();
		},
	});
	assert.deepEqual(await kind(context(`http://127.0.0.1:${address.port}`)), {
		leaseLost: false,
		outcome: "completed",
	});
	assert.deepEqual(requests, ["/internal/agent/runs/run/review/end"]);
});

void test("an away provider hands off the run without finishing it", async (t) => {
	const root = await folder(t);
	const kind = reviewKind({
		prepare: async () => undefined,
		folder: root,
		runHost: async () => {
			throw new AwayError("PROVIDER_UNAVAILABLE");
		},
	});
	assert.deepEqual(await kind(context("http://gateway.invalid")), {
		leaseLost: false,
		outcome: "handed_on",
		cause: "PROVIDER_UNAVAILABLE",
	});
});

void test("a fault from the host reports its masked message for a charged failure", async (t) => {
	const root = await folder(t);
	const kind = reviewKind({
		prepare: async () => undefined,
		folder: root,
		runHost: async () => {
			throw new Error("Cannot finish with token-fixture");
		},
	});
	const outcome = await kind(context("http://gateway.invalid"));
	assert.deepEqual(outcome, {
		leaseLost: false,
		outcome: "handed_on",
		cause: "WORKFLOW_FAILED",
		answer: "Cannot finish with [credential]",
	});
});

void test("the server adapter replays transient failures and redacts persisted text", async () => {
	const requests: { method: string | undefined; url: string; body: BodyInit | null | undefined }[] =
		[];
	const server = reviewServer(context("http://gateway.invalid"), async (input, init) => {
		requests.push({
			method: init?.method,
			url: input instanceof Request ? input.url : input.toString(),
			body: init?.body,
		});
		if (requests.length === 1) {
			return new Response(null, { status: 503 });
		}
		return new Response(null, { status: 204 });
	});
	await server.log("id", [{ at: 1, text: "A token-fixture in the log" }]);
	assert.deepEqual(
		requests,
		Array.from({ length: 2 }, () => ({
			method: "PUT",
			url: "http://gateway.invalid/internal/agent/runs/run/review/calls/id/log",
			body: '[{"at":1,"text":"A [credential] in the log"}]',
		})),
	);
});

void test("only the limit on a new call reports a full journal", async () => {
	let detail = "LIMIT";
	const server = reviewServer(context("http://gateway.invalid"), async () =>
		Response.json({ detail }, { status: 422 }),
	);
	const begin = async () =>
		server.begin({
			key: "0".repeat(64),
			kind: "WORKFLOW",
			asked: { workflow: "review", practices: ["P"], people: [] },
		});
	await assert.rejects(begin(), { name: "JournalFullError", message: "LIMIT" });
	await assert.rejects(
		server.end("call", { failure: { reason: "WORKFLOW_FAILED", message: "Failed" } }),
		{ name: "Error", message: "LIMIT" },
	);
	detail = "Choose practices of this review.";
	await assert.rejects(begin(), { name: "Error", message: detail });
});

void test("the server adapter distinguishes a refused answer from an ended attempt", async () => {
	let requests = 0;
	const server = reviewServer(context("http://gateway.invalid"), async () => {
		requests += 1;
		return requests === 1
			? Response.json({ detail: "The result needs a quote" }, { status: 422 })
			: Response.json({ detail: "ATTEMPT_ENDED" }, { status: 409 });
	});
	const result = { outcome: "DOES_NOT_APPLY", reason: "No applicable change" } as const;
	await assert.rejects(
		server.save("practice", {
			results: [{ ...result, practice: "practice", person: null }],
			facts: { read: [], agents: { asked: 0, failed: 0 }, notCaptured: [] },
		}),
		/needs a quote/u,
	);
	await assert.rejects(server.finish(), { name: "AttemptEndedError" });
});

void test("the server adapter reads readers, passes a correction and retries the same feedback write", async () => {
	const paths: string[] = [];
	const writes: (BodyInit | null | undefined)[] = [];
	const entry = {
		id: "reader",
		person: "41",
		place: "PAGE",
		results: [],
		said: [],
		earlier: [
			{ id: "earlier-result", practice: "practice", reason: "The test missed a boundary." },
		],
	};
	const server = reviewServer(context("http://gateway.invalid"), async (input, init) => {
		const { pathname } = new URL(input instanceof Request ? input.url : input);
		const route = pathname.slice(pathname.indexOf("/review/") + "/review/".length);
		assert.ok(init !== undefined);
		const { method, body } = init;
		assert.ok(typeof method === "string");
		paths.push(`${method} ${route}`);
		switch (route) {
			case "feedback/readers": {
				assert.equal(body, undefined);
				return Response.json([entry]);
			}
			case "feedback/check": {
				assert.equal(body, JSON.stringify({ reader: "reader", answer: { nothing: true } }));
				return Response.json({ detail: "Check the cards field." }, { status: 422 });
			}
			case "feedback": {
				writes.push(body);
				return new Response(null, { status: writes.length === 1 ? 503 : 204 });
			}
			default: {
				return assert.fail(`Unexpected route ${route}`);
			}
		}
	});
	assert.deepEqual(await server.readers(), [entry]);
	assert.equal(await server.checkFeedback("reader", { nothing: true }), "Check the cards field.");
	const body = { pieces: [{ reader: "reader", answer: { nothing: true } }] };
	await server.feedback(body);
	assert.deepEqual(paths, [
		"GET feedback/readers",
		"POST feedback/check",
		"PUT feedback",
		"PUT feedback",
	]);
	assert.deepEqual(writes, [JSON.stringify(body), JSON.stringify(body)]);
});
