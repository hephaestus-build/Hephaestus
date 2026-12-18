import assert from "node:assert/strict";
import { test } from "node:test";

import { ArtifactHttpError, requestArtifact } from "./artifact-http.ts";

const URL_ = "https://assets.example/release/file.txt";
const quick = { attempts: 4, delayMs: 0 };

function answering(first: () => Response, ...rest: (() => Response)[]) {
	const answers = [first, ...rest];
	let calls = 0;
	const fetch = async () => {
		const answer = answers[Math.min(calls, answers.length - 1)] ?? first;
		calls += 1;
		return answer();
	};
	return { fetch, calls: () => calls };
}

void test("a 5xx, a 429 and a network failure are tried again until an answer arrives", async (context) => {
	const server = answering(
		() => new Response("busy", { status: 504 }),
		() => new Response("slow down", { status: 429 }),
		() => {
			throw new TypeError("fetch failed");
		},
		() => new Response("content"),
	);
	context.mock.method(globalThis, "fetch", server.fetch);
	const { bytes } = await requestArtifact(URL_, {}, quick);
	assert.equal(new TextDecoder().decode(bytes), "content");
	assert.equal(server.calls(), 4);
});

void test("a lasting 5xx stops after the last attempt with its status", async (context) => {
	const server = answering(() => new Response("busy", { status: 504 }));
	context.mock.method(globalThis, "fetch", server.fetch);
	await assert.rejects(
		requestArtifact(URL_, {}, quick),
		(error) => error instanceof ArtifactHttpError && error.status === 504,
	);
	assert.equal(server.calls(), 4);
});

void test("a 404 is not tried again", async (context) => {
	const server = answering(() => new Response("missing", { status: 404 }));
	context.mock.method(globalThis, "fetch", server.fetch);
	await assert.rejects(
		requestArtifact(URL_, {}, quick),
		(error) => error instanceof ArtifactHttpError && error.status === 404,
	);
	assert.equal(server.calls(), 1);
});

void test("a body over the byte limit fails at once and is not tried again", async (context) => {
	const server = answering(() => new Response(new Uint8Array(11)));
	context.mock.method(globalThis, "fetch", server.fetch);
	await assert.rejects(requestArtifact(URL_, { maxBytes: 10 }, quick), /exceeds 10 bytes/u);
	assert.equal(server.calls(), 1);
	const exact = answering(() => new Response(new Uint8Array(10)));
	context.mock.method(globalThis, "fetch", exact.fetch);
	const { bytes } = await requestArtifact(URL_, { maxBytes: 10 }, quick);
	assert.equal(bytes.byteLength, 10);
});
