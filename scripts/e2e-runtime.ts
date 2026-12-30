/**
 * The runtime that the packaged server of the browser suites talks to, with a stand-in for each model:
 * `node scripts/e2e-runtime.ts`. It serves until it is stopped.
 *
 * The stand-in answers `ANSWERED` and no other question. Any other question stays in progress until somebody stops it, so
 * a test can look at the page while Hephaestus works.
 *
 * `HEPHAESTUS_RUNTIME_URL` is where it listens and `HEPHAESTUS_RUNTIME_PORT` is the server's port for its calls, as the
 * server reads them. Both share `HEPHAESTUS_RUNTIME_TOKEN`. `HEPHAESTUS_E2E_RUNTIME_STATE` is a new folder for what the
 * sessions store, which `scripts/promises/session-store.ts` searches.
 *
 * It also serves the server's evidence bucket at `HEPHAESTUS_EVIDENCE_ENDPOINT`, because a review and a test case save
 * copies of their evidence there.
 */
import { spawn } from "node:child_process";
import { once } from "node:events";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { createServer, type IncomingMessage, type Server } from "node:http";
import { createRequire } from "node:module";
import path from "node:path";

import { asArray, asRecord, asString, isRecord, parseJson } from "./lib/json.ts";
import { run } from "./lib/process.ts";
import { engineWithProvider } from "./lib/replay-engine.ts";
import { standInBucket } from "./lib/stand-in-bucket.ts";

const RUNTIME = path.join(import.meta.dirname, "../runtime");
/** `webapp/e2e/seed.sql` offers this model to people who chose In-house only. */
const SEEDED = { id: 3, name: "in-house-model" };
/** `scripts/promises/reviewed-workspace.ts` adds a model with this name for each workspace, and the server gives the IDs. */
const ADDED = "stand-in";
const LAST_ID = 1000;
const bindings = Object.fromEntries(
	Array.from({ length: LAST_ID }, (_, index) => index + 1).map((id) => [
		`instance:${id}`,
		{ model: id === SEEDED.id ? SEEDED.name : ADDED, url: "https://provider/v1/chat/completions" },
	]),
);

/** The question that gets an answer, and the start of that answer: `webapp/e2e/conversation.spec.ts`. */
const ANSWERED = "How do I keep my pull requests small?";
const ANSWER =
	"Split the work by behaviour: one pull request per change a reviewer can judge on its own.";

/** What the person asked in the turn of this request, or undefined for a request that is no turn. */
export function questionOf(request: string): string | undefined {
	const texts = asArray(asRecord(parseJson(request), "request").messages, "messages")
		.map((message) => asRecord(message, "message"))
		.filter(({ role }) => role === "user")
		.map(({ content }) =>
			typeof content === "string"
				? content
				: asArray(content, "content")
						.map((part) => (isRecord(part) && typeof part.text === "string" ? part.text : ""))
						.join("\n"),
		);
	const input = texts.findLast((text) => text.startsWith("Input of this turn."));
	return /^The person wrote:\n(?<text>[^\n]*)/mu.exec(input ?? "")?.groups?.text;
}

/** One completion that calls the tool with which Hephaestus answers. */
function completion(question: string): string {
	const chunk = {
		id: "stand-in",
		created: 1,
		model: ADDED,
		object: "chat.completion.chunk",
		choices: [
			{
				index: 0,
				delta: {
					role: "assistant",
					tool_calls: [
						{
							index: 0,
							id: crypto.randomUUID(),
							type: "function",
							function: {
								name: "reply",
								arguments: JSON.stringify({ text: `${ANSWER}\n\nYou asked: ${question}` }),
							},
						},
					],
				},
				finish_reason: "tool_calls",
			},
		],
		usage: { prompt_tokens: 100, completion_tokens: 20 },
	};
	return `data: ${JSON.stringify(chunk)}\n\ndata: [DONE]\n\n`;
}

async function read(request: IncomingMessage): Promise<string> {
	const chunks: Buffer[] = [];
	for await (const part of request) {
		chunks.push(Buffer.isBuffer(part) ? part : Buffer.from(String(part)));
	}
	return Buffer.concat(chunks).toString("utf8");
}

export function standInModel(): Server {
	return createServer((request, response) => {
		void (async () => {
			try {
				const question = questionOf(await read(request));
				if (question?.startsWith(ANSWERED) === true) {
					response
						.writeHead(200, { "content-type": "text/event-stream" })
						.end(completion(question));
				}
			} catch {
				response.writeHead(400).end();
			}
		})();
	});
}

async function serve(): Promise<void> {
	const { env } = process;
	const token = env.HEPHAESTUS_RUNTIME_TOKEN ?? "";
	const { host } = new URL(env.HEPHAESTUS_RUNTIME_URL ?? "http://127.0.0.1:8787");
	const server = `127.0.0.1:${env.HEPHAESTUS_RUNTIME_PORT ?? "8098"}`;
	await run(process.execPath, ["build.ts"], { cwd: RUNTIME });
	const model = standInModel();
	model.listen(0, "127.0.0.1");
	await once(model, "listening");
	const address = model.address();
	if (address === null || typeof address === "string") {
		throw new Error("The stand-in model has no port");
	}
	const endpoint = new URL(
		asString(env.HEPHAESTUS_EVIDENCE_ENDPOINT, "HEPHAESTUS_EVIDENCE_ENDPOINT"),
	);
	const bucket = standInBucket(
		asString(env.HEPHAESTUS_EVIDENCE_BUCKET, "HEPHAESTUS_EVIDENCE_BUCKET"),
	);
	bucket.listen(Number(endpoint.port), endpoint.hostname);
	await once(bucket, "listening");
	const config = path.join(RUNTIME, "dist/e2e.capnp");
	const engine = readFileSync(path.join(RUNTIME, "engine.capnp"), "utf8");
	writeFileSync(config, engineWithProvider(engine, `127.0.0.1:${address.port}`));
	const state = env.HEPHAESTUS_E2E_RUNTIME_STATE;
	if (state === undefined) {
		throw new Error("Set HEPHAESTUS_E2E_RUNTIME_STATE to a new folder");
	}
	mkdirSync(state, { recursive: true });
	const workerd = asRecord(createRequire(path.join(RUNTIME, "package.json"))("workerd"), "workerd");
	const worker = spawn(
		asString(workerd.default, "the path of workerd"),
		[
			"serve",
			"--experimental",
			"-I",
			"dist",
			`--socket-addr=h=${host}`,
			`--external-addr=java=${server}`,
			`--directory-path=do-storage=${state}`,
			config,
		],
		{
			cwd: RUNTIME,
			stdio: ["ignore", "inherit", "inherit"],
			env: {
				HEPHAESTUS_RUNTIME_TOKEN: token,
				MODEL_BINDINGS: JSON.stringify(bindings),
			},
		},
	);
	for (const signal of ["SIGINT", "SIGTERM"] as const) {
		process.once(signal, () => {
			worker.kill();
		});
	}
	await once(worker, "exit");
	for (const standIn of [model, bucket]) {
		standIn.closeAllConnections();
		standIn.close();
	}
	process.exitCode = worker.exitCode ?? 0;
}

if (import.meta.main) {
	await serve();
}
