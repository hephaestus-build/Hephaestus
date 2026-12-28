import assert from "node:assert/strict";
import { once } from "node:events";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { test, type TestContext } from "node:test";

import type { RunContext } from "../../../main/resources/agent/driver.ts";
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

const realReview = await readFile(
	new URL("../../../main/resources/workflows/review.ts", import.meta.url),
	"utf8",
);

async function folder(t: TestContext, workflow = realReview) {
	const root = await mkdtemp(path.join(tmpdir(), "review-kind-"));
	t.after(async () => rm(root, { force: true, recursive: true }));
	await writeFile(
		path.join(root, "review.json"),
		JSON.stringify({
			kind: "scm.issue",
			name: "Test issue",
			item: {},
			scope: "ITEM",
			practices: [],
			workflows: {},
			review: { digest: "a".repeat(64), files: { "workflow.ts": workflow } },
			deadline: Date.now() + 30_000,
			budget: null,
			limits: {
				agentsAtOnce: 4,
				calls: 1000,
				modelCallsOfAgent: 40,
				answerBytes: 131_072,
				contextTokens: 32_768,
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
	const kind = reviewKind(async () => undefined, root);
	assert.deepEqual(await kind(context(`http://127.0.0.1:${address.port}`)), {
		leaseLost: false,
		outcome: "completed",
	});
	assert.deepEqual(requests, ["/internal/agent/runs/run/review/end"]);
});

void test("an away provider hands off the run without finishing it", async (t) => {
	const root = await folder(t);
	const kind = reviewKind(async () => {
		throw new AwayError("PROVIDER_UNAVAILABLE");
	}, root);
	assert.deepEqual(await kind(context("http://gateway.invalid")), {
		leaseLost: false,
		outcome: "handed_on",
		cause: "PROVIDER_UNAVAILABLE",
	});
});

void test("a fault from the real host reports its masked message for a charged failure", async (t) => {
	const root = await folder(
		t,
		`
		export const meta = { name: "Review", phases: [] };
		export default function review() { throw new Error("Cannot finish with token-fixture"); }
	`,
	);
	const kind = reviewKind(async () => undefined, root);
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
	await server.log("id", ["A token-fixture in the log"]);
	assert.deepEqual(
		requests,
		Array.from({ length: 2 }, () => ({
			method: "PUT",
			url: "http://gateway.invalid/internal/agent/runs/run/review/calls/id/log",
			body: '["A [credential] in the log"]',
		})),
	);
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
	assert.equal(await server.check("practice", result, {}), "The result needs a quote");
	await assert.rejects(server.finish(), { name: "AttemptEndedError" });
});
