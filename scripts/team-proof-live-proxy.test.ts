import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { once } from "node:events";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { createServer, type IncomingHttpHeaders } from "node:http";
import { createServer as createNetServer } from "node:net";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { asArray, asRecord } from "./lib/json.ts";
import { liveUpstream } from "./team-proof-live-proxy.ts";

/** A key-shaped value that must reach the upstream and nothing else. */
const KEY = "sk-team-proof-test-0123456789";

async function freePort(): Promise<number> {
	const server = createNetServer();
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const address = server.address();
	server.close();
	if (address === null || typeof address === "string") {
		throw new TypeError("no port");
	}
	return address.port;
}

interface Received {
	method: string | undefined;
	url: string | undefined;
	headers: IncomingHttpHeaders;
	body: string;
	/** How many records the forwarder served when the request arrived here. */
	recorded: number;
}

/**
 * A local upstream that keeps what it received and streams two SSE events. It writes the second only after
 * `release`, so a client that reads the first before then proves that the forwarder streams.
 */
async function withUpstream(
	body: (upstream: string, received: Received[], release: () => void) => Promise<void>,
	forwarder: () => string,
): Promise<void> {
	const received: Received[] = [];
	const gate = new EventTarget();
	let released = false;
	const server = createServer((request, response) => {
		void (async () => {
			const chunks: Buffer[] = [];
			for await (const chunk of request) {
				chunks.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(String(chunk)));
			}
			const records = await fetch(`${forwarder()}/requests?after=0`);
			const served: unknown = await records.json();
			received.push({
				method: request.method,
				url: request.url,
				headers: request.headers,
				body: Buffer.concat(chunks).toString("utf8"),
				recorded: asArray(served, "records").length,
			});
			if (request.method === "GET") {
				response.writeHead(200, { "content-type": "application/json" }).end('{"data":[]}');
				return;
			}
			response.writeHead(200, { "content-type": "text/event-stream" });
			response.write('data: {"part":1}\n\n');
			if (!released) {
				await once(gate, "release");
			}
			response.end('data: {"part":2}\n\ndata: [DONE]\n\n');
		})();
	});
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const address = server.address();
	if (address === null || typeof address === "string") {
		throw new TypeError("no port");
	}
	try {
		await body(`http://127.0.0.1:${address.port}/v1`, received, () => {
			released = true;
			gate.dispatchEvent(new Event("release"));
		});
	} finally {
		server.closeAllConnections();
		server.close();
	}
}

/** Starts the forwarder and returns its base URL and everything it printed so far. */
async function startForwarder(upstream: string, extra: readonly string[] = []) {
	const port = await freePort();
	const child = spawn(
		process.execPath,
		["scripts/team-proof-live-proxy.ts", "--upstream", upstream, "--port", String(port), ...extra],
		{ stdio: ["ignore", "pipe", "pipe"] },
	);
	let printed = "";
	child.stdout.on("data", (chunk: Buffer) => {
		printed += chunk.toString("utf8");
	});
	const started = once(child.stderr, "data");
	child.stderr.on("data", (chunk: Buffer) => {
		printed += chunk.toString("utf8");
	});
	await started;
	return { base: `http://127.0.0.1:${port}`, printed: () => printed, stop: () => child.kill() };
}

const request = JSON.stringify({
	model: "m",
	stream: true,
	messages: [{ content: "CANARY-LIVE" }],
});

await test("the forwarder records a model request before it leaves, passes the header through and streams", async () => {
	let base = "";
	await withUpstream(
		async (upstream, received, release) => {
			const forwarder = await startForwarder(upstream);
			base = forwarder.base;
			try {
				const answer = await fetch(`${base}/v1/chat/completions?api-version=1`, {
					method: "POST",
					headers: { authorization: `Bearer ${KEY}`, "content-type": "application/json" },
					body: request,
				});
				assert.equal(answer.status, 200);
				assert.equal(answer.headers.get("content-type"), "text/event-stream");
				const reader = answer.body?.getReader();
				assert.ok(reader);
				const first = await reader.read();
				// The upstream has not written its second event yet, so this part came through on its own.
				assert.match(new TextDecoder().decode(first.value), /"part":1/u);
				release();
				let rest = "";
				for (let part = await reader.read(); !part.done; part = await reader.read()) {
					rest += new TextDecoder().decode(part.value);
				}
				assert.match(rest, /"part":2[\s\S]*\[DONE\]/u);

				// The connection probe reads the model list; it is forwarded, but it is no model request.
				const models = await fetch(`${base}/v1/models`, {
					headers: { authorization: `Bearer ${KEY}` },
				});
				assert.equal(models.status, 200);

				assert.deepEqual(
					received.map(({ method, url, body, recorded }) => ({ method, url, body, recorded })),
					[
						{
							method: "POST",
							url: "/v1/chat/completions?api-version=1",
							body: request,
							recorded: 1,
						},
						{ method: "GET", url: "/v1/models", body: "", recorded: 1 },
					],
				);
				assert.equal(received.at(0)?.headers.authorization, `Bearer ${KEY}`);
				assert.equal(received.at(0)?.headers["content-type"], "application/json");

				const served = await fetch(`${base}/requests?after=0`);
				const text = await served.text();
				assert.deepEqual(JSON.parse(text), [
					{
						call: 1,
						sha256: createHash("sha256").update(request).digest("hex"),
						body: request,
						headers: { "content-type": "application/json" },
						refused: null,
						status: 200,
					},
				]);
				const after = await fetch(`${base}/requests?after=1`);
				assert.deepEqual(await after.json(), []);
				// The journey reads the forwarder as it reads the replay fake, but there is no script to read.
				const script = await fetch(`${base}/script`);
				assert.equal(script.status, 404);
				await script.arrayBuffer();
				assert.doesNotMatch(text, new RegExp(KEY, "u"));
				assert.doesNotMatch(forwarder.printed(), new RegExp(KEY, "u"));
			} finally {
				forwarder.stop();
			}
		},
		() => base,
	);
});

/** A local gateway that refuses every key with `status`, and counts what reached it. */
async function withRefusingUpstream(
	status: 401 | 403,
	body: (upstream: string, reached: () => number) => Promise<void>,
) {
	let reached = 0;
	const server = createServer((_request, response) => {
		reached += 1;
		response
			.writeHead(status, { "content-type": "application/json" })
			.end('{"error":{"type":"auth"}}');
	});
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const address = server.address();
	if (address === null || typeof address === "string") {
		throw new TypeError("no port");
	}
	try {
		await body(`http://127.0.0.1:${address.port}/v1`, () => reached);
	} finally {
		server.closeAllConnections();
		server.close();
	}
}

await test("after the gateway refuses the key, the forwarder refuses every further call and forwards nothing", async () => {
	for (const status of [401, 403] as const) {
		await withRefusingUpstream(status, async (upstream, reached) => {
			const forwarder = await startForwarder(upstream);
			try {
				const ask = async (method: string) => {
					const answer = await fetch(`${forwarder.base}/v1/chat/completions`, {
						method,
						headers: { authorization: `Bearer ${KEY}` },
						...(method === "POST" ? { body: request } : {}),
					});
					const text = await answer.text();
					assert.doesNotMatch(text, new RegExp(KEY, "u"));
					return answer.status;
				};
				assert.deepEqual(
					[await ask("POST"), await ask("POST"), await ask("GET")],
					[status, 403, 403],
				);
				assert.equal(reached(), 1, String(status));
				const listed = await fetch(`${forwarder.base}/requests`);
				assert.deepEqual(
					asArray(await listed.json(), "records").map((entry) => {
						const { call, refused, status: answered } = asRecord(entry, "record");
						return [call, refused, answered];
					}),
					[
						[1, null, status],
						[2, `the gateway refused the key (${String(status)})`, 403],
					],
				);
				assert.doesNotMatch(forwarder.printed(), new RegExp(KEY, "u"));
			} finally {
				forwarder.stop();
			}
		});
	}
});

await test("the live upstream is an https base URL that ends in /v1", () => {
	assert.equal(liveUpstream("https://gateway.example/v1").href, "https://gateway.example/v1");
	assert.equal(liveUpstream("https://gateway.example/api/v1/").pathname, "/api/v1/");
	assert.equal(liveUpstream("http://127.0.0.1:9/v1").protocol, "http:");
	for (const refused of [
		"http://gateway.example/v1",
		"https://gateway.example/",
		"https://gateway.example/v1?key=x",
		"https://user:pass@gateway.example/v1",
		"gateway.example/v1",
	]) {
		assert.throws(() => liveUpstream(refused), /https:\/\/ base URL/u, refused);
	}
});

await test("the forwarder takes calls only from the release and reaches only DNS and HTTPS", async () => {
	const work = await mkdtemp(path.join(tmpdir(), "heph-live-fixture-"));
	try {
		const replay = path.join(work, "replay.json");
		const out = path.join(work, "provider.json");
		await writeFile(
			replay,
			JSON.stringify({
				provenance: "assumed",
				source: "test",
				samples: [{ ttftMs: 0, durationMs: 0, inputTokens: 1, outputTokens: 1, status: 200 }],
			}),
		);
		const fixture = spawn(
			process.execPath,
			[
				"scripts/capacity-fixture.ts",
				"--namespace",
				"capacity-bench-turn-roll",
				"--replay",
				replay,
				"--out",
				out,
				"--client",
				"hephaestus",
				"--live-upstream",
				"https://gateway.example/v1",
			],
			{ stdio: "ignore" },
		);
		const exit: unknown[] = await once(fixture, "exit");
		assert.equal(exit[0], 0);
		const items = asArray(asRecord(JSON.parse(await readFile(out, "utf8")), "list").items, "items")
			.map((item) => asRecord(item, "item"))
			.filter((item) => asRecord(item.metadata, "metadata").name === "live");
		const deployment = JSON.stringify(items.find((item) => item.kind === "Deployment"));
		assert.match(
			deployment,
			/team-proof-live-proxy\.ts","--upstream","https:\/\/gateway\.example\/v1"/u,
		);
		const policy = asRecord(
			items.find((item) => item.kind === "NetworkPolicy")?.spec,
			"live NetworkPolicy",
		);
		assert.deepEqual(policy.ingress, [
			{
				from: [
					{ namespaceSelector: { matchLabels: { "kubernetes.io/metadata.name": "hephaestus" } } },
				],
				ports: [{ protocol: "TCP", port: 8080 }],
			},
		]);
		assert.deepEqual(policy.egress, [
			{
				ports: [
					{ protocol: "UDP", port: 53 },
					{ protocol: "TCP", port: 53 },
				],
			},
			{ ports: [{ protocol: "TCP", port: 443 }] },
		]);
	} finally {
		await rm(work, { recursive: true, force: true });
	}
});

await test("no credential reaches a record, /requests, the output or an error answer", async () => {
	const other = "xk-team-proof-other-9876543210";
	const headers = {
		authorization: `Bearer ${KEY}`,
		"x-api-key": other,
		"content-type": "application/json",
		"x-request-id": "req-1",
	};
	const leaks = (text: string) => text.includes(KEY) || text.includes(other);
	// Forwarded, then refused by the gateway and by the forwarder, then with no upstream to reach.
	let base = "";
	await withUpstream(
		async (upstream, received, release) => {
			release();
			const forwarder = await startForwarder(upstream);
			base = forwarder.base;
			try {
				const answer = await fetch(`${base}/v1/chat/completions`, {
					method: "POST",
					headers,
					body: request,
				});
				assert.equal(answer.status, 200);
				assert.equal(leaks(await answer.text()), false);
				assert.equal(received.at(0)?.headers["x-api-key"], other);
				const listed = await fetch(`${base}/requests`);
				const served = await listed.text();
				assert.deepEqual(asRecord(asArray(JSON.parse(served), "records")[0], "record").headers, {
					"content-type": "application/json",
					"x-request-id": "req-1",
				});
				assert.equal(leaks(served), false);
				assert.equal(leaks(forwarder.printed()), false);
			} finally {
				forwarder.stop();
			}
		},
		() => base,
	);
	// The gateway refuses the key (401), then the forwarder refuses the next call itself (403).
	await withRefusingUpstream(401, async (upstream) => {
		const forwarder = await startForwarder(upstream);
		try {
			let answered = "";
			for (const status of [401, 403]) {
				const answer = await fetch(`${forwarder.base}/v1/chat/completions`, {
					method: "POST",
					headers,
					body: request,
				});
				assert.equal(answer.status, status);
				answered += await answer.text();
			}
			const listed = await fetch(`${forwarder.base}/requests`);
			const served = await listed.text();
			assert.equal(leaks(answered + served + forwarder.printed()), false, "401 and 403");
		} finally {
			forwarder.stop();
		}
	});
	const unreachable = await startForwarder(`http://127.0.0.1:${await freePort()}/v1`);
	try {
		const answer = await fetch(`${unreachable.base}/v1/chat/completions`, {
			method: "POST",
			headers,
			body: request,
		});
		assert.equal(answer.status, 502);
		const answered = await answer.text();
		const listed = await fetch(`${unreachable.base}/requests`);
		const served = await listed.text();
		assert.equal(leaks(answered + served + unreachable.printed()), false, "502");
	} finally {
		unreachable.stop();
	}
});

await test("a call limit, when given, refuses the calls over it and forwards none of them", async () => {
	let base = "";
	await withUpstream(
		async (upstream, received, release) => {
			release();
			const forwarder = await startForwarder(upstream, ["--max-calls", "1"]);
			base = forwarder.base;
			const ask = async () => {
				const answer = await fetch(`${base}/v1/chat/completions`, {
					method: "POST",
					body: request,
				});
				await answer.arrayBuffer();
				return answer.status;
			};
			try {
				assert.deepEqual([await ask(), await ask()], [200, 403]);
				assert.equal(received.length, 1);
				const served = await fetch(`${base}/requests`);
				assert.deepEqual(
					asArray(await served.json(), "records").map((entry) => {
						const { call, refused } = asRecord(entry, "record");
						return [call, refused];
					}),
					[
						[1, null],
						[2, "over the call limit"],
					],
				);
			} finally {
				forwarder.stop();
			}
		},
		() => base,
	);
});
