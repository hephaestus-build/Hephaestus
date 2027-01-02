import assert from "node:assert/strict";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdtempDisposableSync, readFileSync, unlinkSync, writeFileSync } from "node:fs";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { z } from "zod";
import { workflowData } from "#src/platform/runtime/schema.ts";
import { publish } from "#src/reviews/workflows/graph/publish.ts";
import { granted, permission } from "./provider.ts";
import { answered, Workers } from "./workers.ts";

const token = randomBytes(32).toString("hex");
const digest = (text: string) => createHash("sha256").update(text).digest("hex");
const pin = {
	work: "work",
	revision: "revision",
	asOf: new Date(Date.now() - 60_000).toISOString(),
	manifest: { id: "m", digest: "m" },
};
const data = workflowData.parse({
	name: "Review comments",
	on: { item: "pull_request", events: ["new_version"] },
	reads: [{ partType: "comment", required: true }],
	criteria: [
		{
			key: "clarity",
			question: "Does it say what to change?",
			expectation: "The comment says what to change.",
			subject: "comment",
			instructions: "Judge the comment.",
			responsible: { scope: "SUBJECT", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "useful-comments" }],
			form: "RUBRIC",
			options: [
				{
					key: "unclear",
					label: "Unclear",
					description: "It does not.",
					interpretation: "NOT_MET",
				},
				{
					key: "clear",
					label: "Clear",
					description: "It says what to change.",
					interpretation: "MET",
				},
			],
		},
	],
});
const method = publish(
	"workflow.ts",
	`export default async (kit) => {
		await kit.check(["clarity"], { label: "Read", by: kit.model("judge", { secondLook: true }) });
	}`,
	undefined,
	data,
);
const version = { id: "v", workflow: "w", digest: digest(method.source) };
const comments = { c1: "Return early here.", c2: "Fix this." };

const calls: string[] = [];
const results: unknown[] = [];
const failures: unknown[] = [];
let ended = Promise.withResolvers<null>();
const ends: unknown[] = [];
// The engine loses its process while the second look waits for the provider.
let crash = false;
let refuse = false;
let gone = false;

function read(op: string, input: Record<string, unknown>) {
	const members = Object.entries(comments);
	const receipt = {
		id: `receipt-${op}`,
		pin,
		query: { op, ...input },
		scope: "comment",
		status: "complete",
		omitted: [],
		matches: members.length,
		total: members.length,
		scanned: members.length,
	};
	const item = {
		item: "work",
		kind: "pull_request",
		common: "pull_request",
		instructions: "",
		filterHelp: "",
		partTypes: {},
		relations: {},
		partType: "comment",
	};
	if (op === "search") {
		const items = members.map(([partKey]) => ({ ...item, partKey, version: `v-${partKey}` }));
		return {
			receipt,
			pages: [],
			result: { state: "candidates", items, completeAt: pin.asOf },
		};
	}
	return {
		receipt,
		pages: members.map(([member, text]) => ({
			id: `page-${member}`,
			path: member,
			partType: "comment",
			partKey: member,
			version: `v-${member}`,
			source: member,
			revision: "r",
			receipt: receipt.id,
			from: 1,
			to: 1,
			text,
			plain: text,
		})),
		result: { state: "opened", ...item, version: "revision", evidence: receipt.id, content: [] },
	};
}
const payload = z.looseObject({});
function answer(op: string, body: unknown) {
	const given = payload.parse(body);
	switch (op) {
		case "start": {
			return { accepted: true };
		}
		case "context": {
			const { source, nodes, roles } = method;
			return {
				state: "available",
				value: { id: version.id, digest: version.digest, source, nodes, roles },
			};
		}
		case "search":
		case "open": {
			return read(op, payload.parse(given.input));
		}
		case "reserve": {
			return granted();
		}
		case "dispatch": {
			return permission;
		}
		case "settle": {
			return { recorded: true };
		}
		case "detail": {
			return { id: given.id, digest: given.digest };
		}
		case "record": {
			if (given.kind === "end") {
				ends.push(given.state);
				ended.resolve(null);
			}
			return { position: given.position };
		}
		case "result": {
			results.push(body);
			return { recorded: true };
		}
		default: {
			return assert.fail(`A run with criteria must not call ${op}`);
		}
	}
}
function completion() {
	const unclear = {
		question: "clarity",
		applies: true,
		option: "unclear",
		because: "It names no change.",
		quotes: [{ page: 2, quote: "Fix this." }],
		findings: [1],
	};
	return JSON.stringify({
		answers: [
			{
				subject: 1,
				question: "clarity",
				applies: true,
				option: "clear",
				quotes: [{ page: 1, quote: "Return early here." }],
			},
			{ ...unclear, subject: 2 },
		],
		findings: [
			{
				n: 1,
				kind: "NEGATIVE",
				subject: 2,
				statement: "The comment does not say what to change.",
				why: "The author has to ask.",
				severity: "MINOR",
				quotes: unclear.quotes,
			},
		],
	});
}
async function handle(req: IncomingMessage, res: ServerResponse) {
	try {
		let raw = "";
		for await (const part of req) {
			raw += part;
		}
		res.setHeader("content-type", "application/json");
		if (req.url === "/v1/chat/completions") {
			calls.push(raw.includes("Answers in doubt") ? "second" : "first");
			if (crash && calls.at(-1) === "second") {
				crash = false;
				await restart();
				return;
			}
			res.end(
				JSON.stringify({
					choices: [{ finish_reason: "stop", message: { content: completion() } }],
					usage: { prompt_tokens: 12, completion_tokens: 4 },
				}),
			);
			return;
		}
		const { op, body } = z.object({ op: z.string(), body: z.unknown() }).parse(JSON.parse(raw));
		if (op === "result" && refuse) {
			refuse = false;
			res.end(JSON.stringify({ ok: false, reason: "invalid" }));
			return;
		}
		if (op === "context" && gone) {
			res.end(JSON.stringify({ ok: false, reason: "gone" }));
			return;
		}
		res.end(JSON.stringify({ ok: true, value: answer(op, body) }));
	} catch (error) {
		failures.push(error);
		ended.resolve(null);
		res.destroy();
	}
}
await using server = createServer((req, res) => {
	void handle(req, res);
});
server.listen(0, "127.0.0.1");
await once(server, "listening");
const address = server.address();
assert.ok(address !== null && typeof address === "object");
const callback = address.port;
using disk = mkdtempDisposableSync(path.join(tmpdir(), "criteria-state-"));
await using workers = new Workers();
const config = `criteria-${randomUUID()}`;
writeFileSync(
	`dist/${config}.capnp`,
	readFileSync("dist/engine.capnp", "utf8").replace(
		/\(name="provider",network=.*\),/u,
		`(name="provider",external=(address="127.0.0.1:${callback}",http=())),`,
	),
);
workers.defer(() => unlinkSync(`dist/${config}.capnp`));
const executor = await workers.serve("loader");
const engine = async () =>
	workers.serve(
		config,
		[
			`--external-addr=java=127.0.0.1:${callback}`,
			`--external-addr=executor=127.0.0.1:${executor.port}`,
			`--directory-path=do-storage=${disk.path}`,
		],
		{
			HEPHAESTUS_RUNTIME_TOKEN: token,
		},
	);
let host = await engine();
let started = "";
async function begin(run: string) {
	started = run;
	const response = await answered(async () =>
		fetch(`http://127.0.0.1:${host.port}/internal/runtime/start`, {
			method: "POST",
			headers: {
				"content-type": "application/json",
				authorization: `Bearer ${token}`,
				"x-runtime-workspace": "17",
				"x-runtime-generation": "1",
				"x-runtime-principal": "system",
				"x-runtime-owner": `run:${run}`,
				"x-runtime-audience": "BOARD",
			},
			body: JSON.stringify({
				op: "start",
				key: run,
				workspace: "17",
				body: {
					mode: "official",
					run,
					review: "rv",
					version,
					dependencies: [],
					roles: { id: "roles", digest: "d" },
					pin,
					cause: { source: "event", id: "e1", at: pin.asOf },
					questions: {
						reads: data.reads,
						earlier: [],
						criteria: data.criteria.map((one) => ({
							...one,
							version: "1",
							basis: [
								{
									kind: "PRACTICE",
									name: "Useful comments",
									text: "A comment names the change.",
								},
							],
						})),
					},
				},
			}),
		}),
	);
	assert.match(JSON.stringify(await response.json()), /"ok":true/u);
}
async function restart() {
	const exited = once(host.worker, "exit");
	host.worker.kill("SIGKILL");
	await exited;
	host = await engine();
	await begin(started);
}
async function finish() {
	calls.length = 0;
	results.length = 0;
	ended = Promise.withResolvers<null>();
	await begin(randomUUID());
	await Promise.race([ended.promise, delay(60_000, undefined, { ref: false })]);
	assert.deepEqual(failures, []);
	return results;
}
const shape = z.object({
	scopes: z.array(
		z.object({
			criterion: z.string(),
			complete: z.boolean(),
			notChecked: z.array(z.unknown()),
		}),
	),
	checks: z.array(
		z.object({
			subject: z.object({ partKey: z.string() }),
			answer: z.string(),
			outputs: z.array(z.object({ answer: z.string() })),
			findings: z.array(z.number()),
		}),
	),
	findings: z.array(
		z.object({ n: z.number(), statement: z.string(), quotes: z.array(z.unknown()) }),
	),
	coverage: z.array(z.unknown()).min(1),
});

// The whole path, with a lost engine before the second answer: one result, and no look is paid twice.
crash = true;
const [result, ...others] = await finish();
assert.deepEqual(others, []);
assert.deepEqual(calls.filter((call) => call === "first").length, 1);
const { scopes, checks, findings } = shape.parse(result);
assert.deepEqual(scopes, [{ criterion: "clarity", complete: true, notChecked: [] }]);
assert.deepEqual(ends, ["finished"]);
assert.deepEqual(
	checks.map((one) => [
		one.subject.partKey,
		one.answer,
		one.outputs.map((output) => output.answer),
		one.findings,
	]),
	[
		["c1", "clear", ["clear", "clear"], []],
		["c2", "unclear", ["unclear", "unclear"], [1]],
	],
);
assert.deepEqual(findings, [
	{
		n: 1,
		statement: "The comment does not say what to change.",
		quotes: [{ source: "c2", revision: "r", from: 1, to: 1, quote: "Fix this." }],
	},
]);

// A result that the server refuses still leaves a record: nothing was checked, and why.
refuse = true;
const [nothing, ...more] = await finish();
assert.deepEqual(more, []);
const empty = shape.parse(nothing);
assert.deepEqual([empty.checks, empty.findings], [[], []]);
assert.notEqual(empty.scopes[0]?.notChecked.length, 0);

// A run that fails before its first read tells the reason in a result that the server can take.
gone = true;
const [unread, ...again] = await finish();
assert.deepEqual(again, []);
assert.deepEqual(shape.parse(unread).scopes, [
	{ criterion: "clarity", complete: false, notChecked: [{ reason: "UNAVAILABLE" }] },
]);
