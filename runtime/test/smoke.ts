import assert from "node:assert/strict";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdtempDisposableSync, writeFileSync, readFileSync, unlinkSync } from "node:fs";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { platform, argv, env } from "node:process";
import { setTimeout as delay } from "node:timers/promises";
import { z } from "zod";
import { png } from "./png.ts";
import { answered, bucket, Workers } from "./workers.ts";

const token = randomBytes(32).toString("hex");
const digest = (s: string) => createHash("sha256").update(s).digest("hex");
const run = randomUUID();
const judgment = {
	outcome: "MET",
	summary: "One.",
	evidence: [
		{
			kind: "observed",
			statement: "One.",
			quotes: [{ source: "s", revision: "r", from: 1, to: 1, quote: "One." }],
		},
	],
};
const version = { id: "v", workflow: "w", digest: "" };
const fault = argv[2];
const image = fault === "image";
const parts = fault === "parts" || fault === "overlap";
const wide = fault === "wide" || parts;
const room = parts ? 4 : 6;
const requested =
	new Map([
		["overlap", 70],
		["parts", 6],
	]).get(fault ?? "") ?? 23;
const retryDelay = fault === "parts" ? -500 : 50;
const firstBatch = Math.min(requested, 32);
const waitingForPool = new Set<string>();
const active = new Set<string>();
let peak = 0;
let callbacks = 0;
let peakCallbacks = 0;
const waitingSeen = Promise.withResolvers<null>();
const failFirstCall = fault === "known" || fault === "truncated" || fault === "throttled";
// The workflow check asks for another round until the round in the map.
const rounds = new Map([
	["rounds", 3],
	["stuck", 2],
	["continues", 1],
]).get(fault ?? "");
// The step of the earlier run, as Java kept it. Only its first round exists.
const earlierQuestions: unknown[] = [];
let remembered = false;
const waiting = fault === "early" || fault === "wait" || fault === "timeout" || fault === "expired";
const nested = fault?.startsWith("child") ?? false;
const childSource = `export default async ({agent,answer,open})=>{
 const page=await open({item:"work",partType:"text"},"read")
 return agent("judge","Check.",{schema:answer,role:"independent",label:"Judge",evidence:[page]})
}`;
const dependency = { id: "child", workflow: "sub", digest: digest(childSource) };
function workflow() {
	if (parts) {
		return `export default async ({targets,each,open,agent,answer})=>each("targets",targets,async target=>{
 const page=await open({item:"work",partType:"text"},"read")
 const parts=Array.from({length:${requested}},(_,n)=>({id:String(n)}))
 const results=await each("parts",parts,part=>agent("judge","Check "+part.id,{schema:answer,role:"judge",label:"Judge",target,evidence:[page]}))
 if(!results.every(result=>result.ok))throw new Error("Missing part")
 return results[0].value
 })`;
	}
	if (fault === "isolated") {
		return `import {env} from "cloudflare:workers";
 export default async ({targets,each})=>each("targets",targets,async target=>{
 if(Object.keys(env??{}).length!==0)throw new Error("MODEL_UNBOUND"); if(typeof process!=="undefined" && Object.keys(process.env??{}).length>0)throw new Error("UNAVAILABLE")
 try{await fetch("http://127.0.0.1:${callback}/forbidden")}catch{return {kind:"unchecked",reason:"WITHHELD"}}
 throw new Error("UNSUPPORTED")
 })`;
	}
	if (fault === "sibling") {
		return `export default async ({targets,each})=>each("targets",targets,async target=>{
 if(target.id==="b")await new Promise(resolve=>setTimeout(resolve,60000))
 return {kind:"unchecked",reason:"WITHHELD"}
 })`;
	}
	if (nested) {
		return `export default async ({targets,each,child,answer})=>each("targets",targets,async target=>{
 if(target.id==="b")throw new Error("branch")
 return child("child",${JSON.stringify(dependency)},target,answer)
 })`;
	}
	return waiting
		? `export default async ({targets,each,waitFor,log})=>each("targets",targets,async target=>{
 if(target.id==="b")throw new Error("branch")
 log("log","sample detail")
 const result=await waitFor("reply",{thread:"thread",author:"author",withinMs:${fault === "timeout" ? 200 : 42 * 86_400_000}})
 return {kind:"unchecked",reason:result.kind==="reply"?"INELIGIBLE":"WAIT_EXPIRED"}
})`
		: `export default async ({targets,each,open,agent,answer})=>each("targets",targets,async target=>{
 if(target.id==="b")throw new Error("branch")
 let round=0
 const page=await open({item:"work",partType:"text"},"read")
 ${image ? 'if(!page.result.image?.sha256 || "data" in page.result.image) throw new Error("Image reference expected")' : ""}
 ${
		fault === undefined
			? `await open({partType:"text",item:"work"},"repeat")
 await open({item:"work",partType:"text",cursor:"other"},"next")`
			: ""
 }
 return agent("judge","Check.",{schema:answer,role:"judge",label:"Judge",target,evidence:[page],
 ${fault === "limit" ? "tools:{maxInputTokens:1}," : ""}
 ${fault === "rounds" ? 'check:()=>(round+=1)<3?"Again "+round:undefined,' : ""}
 ${fault === "stuck" ? 'check:()=>"Again.",' : ""}
 ${fault === "continues" ? "continues:true," : ""}})
})`;
}
await using server = createServer((req, res) => {
	void handle(req, res);
});
server.listen(0, "127.0.0.1");
await once(server, "listening");
const address = server.address();
assert.ok(address !== null && typeof address === "object");
const callback = address.port;
const source = workflow();
version.digest = digest(source);
// The engine ends a run 30 days after the capture. One scenario is close to that time.
const captured = Date.now() - (fault === "expired" ? 40 * 86_400_000 : 60_000);
const asOf = new Date(captured).toISOString();
const later = new Date(captured + 30_000).toISOString();
const pin = {
	work: "work",
	revision: "revision",
	asOf,
	manifest: { id: "m", digest: "m" },
};
const ids = wide ? Array.from({ length: parts ? 1 : requested }, (_, n) => String(n)) : ["a", "b"];
const targets = ids.map((id) => ({
	id,
	practice: {
		key: wide ? `p${id}` : "p",
		version: "1",
		name: "P",
		text: "Look.",
		whatCountsHere: "",
		required: [],
	},
	about: { kind: "work" },
	problems: [],
	...(fault === "continues"
		? { earlier: { run: "earlier", target: `old-${id}`, revision: "before", problems: [] } }
		: {}),
}));
const assignment = {
	run,
	review: "rv",
	version,
	targets,
	pin,
	roles: { id: "roles", digest: "d" },
	dependencies: nested && fault !== "child-missing" ? [dependency] : [],
	cause: { source: "event", id: "e1", at: asOf },
	...(fault === "trial"
		? { mode: "trial", trial: { mode: "full", version, pin } }
		: { mode: "official" }),
};
const headers = {
	"content-type": "application/json",
	authorization: `Bearer ${token}`,
	"x-runtime-workspace": "17",
	"x-runtime-generation": "1",
	"x-runtime-principal": fault === "timeout" || fault === "expired" ? "account:7" : "system",
	"x-runtime-owner": `run:${run}`,
	"x-runtime-audience": "PERSONAL",
};

let interrupted = false;
const writes = new Map<string, string>();
async function interrupt(point: string) {
	if (fault !== point || interrupted) {
		return false;
	}
	interrupted = true;
	const exited = once(host.worker, "exit");
	host.worker.kill("SIGKILL");
	await exited;
	host = await engine();
	assert.match(JSON.stringify(await post(assignment)), /"ok":true/u);
	return true;
}
// The engine gets SIGTERM while a paid request runs. Java sends the start of an unfinished review again.
let stopping: Promise<void> | undefined;
async function replace() {
	const exited = once(host.worker, "exit");
	host.worker.kill("SIGTERM");
	await exited;
	host = await engine();
	assert.match(JSON.stringify(await post(assignment)), /"ok":true/u);
}
const received: string[] = [];
const calls: string[] = [];
const records: string[] = [];
const reservations = new Set<string>();
const starts: string[] = [];
const readAttempts: string[] = [];
const queries: unknown[] = [];
const kept = new Map<string, string[]>();
const continued: unknown[] = [];
// Larger than the old limit of a stored detail, and than one part.
const long = "One long line. ".repeat(50_000);

function earlierStep() {
	if (earlierQuestions.length > 1) {
		return { state: "unavailable" };
	}
	const text = JSON.stringify({
		kind: "agent",
		path: ["targets", "old-a", "judge"],
		role: "judge",
		prompt: "Check.",
		input: null,
		output: "EARLIER-ANSWER",
		round: 1,
		target: "old-a",
		tools: [{ op: "open", item: "work", partType: "text" }],
		turns: [],
	});
	return { state: "available", value: { text } };
}
function packageFor(body: object) {
	assert.ok("id" in body);
	if (body.id === "child") {
		return {
			id: "child",
			digest: dependency.digest,
			source: childSource,
			nodes: ["read", "judge"],
			roles: fault === "child-unbound" ? ["different"] : ["independent"],
		};
	}
	return {
		id: "v",
		source,
		digest: version.digest,
		nodes: ["targets", "parts", "read", "repeat", "next", "judge", "reply", "log", "child"],
		roles: ["judge"],
	};
}
function refuseClose(slot: string, body: object, res: ServerResponse) {
	if (fault === "reject" && "judgment" in body) {
		calls.push("rejected");
		res.end(JSON.stringify({ ok: false, reason: "invalid" }));
		return true;
	}
	if (fault === "conflict" && slot === "b") {
		calls.push("conflict");
		res.writeHead(409);
		res.end();
		return true;
	}
	return false;
}
const modelCalls = () => calls.filter((c) => c === "model").length;
function finishReason() {
	if (!failFirstCall || modelCalls() !== 1) {
		return "stop";
	}
	return fault === "truncated" ? "length" : "error";
}
// A stopped answer arrives in two pieces. The second request must ask for the rest.
function content(raw: string) {
	const full = JSON.stringify({ kind: "check", judgment });
	if (fault === "throttled-correction" && modelCalls() === 1) {
		return JSON.stringify({ kind: "check" });
	}
	if (fault !== "truncated" || modelCalls() > 2) {
		return full;
	}
	if (modelCalls() === 2) {
		assert.match(raw, /Continue at the exact character/u);
	}
	return modelCalls() === 1 ? full.slice(0, 30) : full.slice(30);
}
const overRate = () =>
	(fault === "throttled" && modelCalls() === 1) ||
	(fault === "throttled-correction" && modelCalls() === 2);
// Disk commits can take longer than the whole run on a quiet machine. Repeated
// requests for the same place in the pool do not count as progress.
async function waitFor(event: string, ready: () => boolean) {
	// A replacement engine waits for the lease of the lost one.
	const idle = bucket === undefined && fault !== "read-outage" ? 15_000 : 60_000;
	let prior = -1;
	let last = performance.now();
	while (!ready()) {
		if (failures[0]) {
			throw failures[0];
		}
		const progress = received.length + reservations.size + calls.length + kept.size + watches.size;
		if (progress !== prior) {
			last = performance.now();
			prior = progress;
		} else if (performance.now() - last >= idle) {
			assert.fail(
				`${fault ?? "success"} stopped before ${event} after ${received.length} events, ${reservations.size} reservations and ${calls.length} calls`,
			);
		}
		await delay(50);
	}
}
async function completion(raw: string, res: ServerResponse) {
	calls.push("model");
	if (image) {
		assert.ok(raw.includes(png.sha256));
		assert.ok(raw.includes(`data:image/png;base64,${png.data}`));
	}
	remembered ||=
		raw.includes("Your earlier look at revision before") && raw.includes("EARLIER-ANSWER");
	if (wide) {
		await waitFor("the first batch of reservations", () => reservations.size >= firstBatch);
	}
	if (await interrupt("provider")) {
		return;
	}
	await stop();
	if (overRate()) {
		res.writeHead(429, { "retry-after": "1" }).end();
		return;
	}
	res.end(
		JSON.stringify({
			choices: [
				{
					finish_reason: finishReason(),
					message: { content: content(raw) },
				},
			],
			usage: { prompt_tokens: 12, completion_tokens: 10 },
		}),
	);
}
/** A paid call that arrives again carries the same request. */
function repeated(receipt: string, raw: string, reserved?: object) {
	const prior = writes.get(receipt);
	if (prior === undefined) {
		writes.set(receipt, raw);
	} else if (wide && reserved) {
		assert.deepEqual(reserved, parseRequest(prior).body);
	} else {
		assert.equal(raw, prior);
	}
}
function page(query: unknown) {
	const text = JSON.stringify(query).includes('"cursor"') ? long : "One.";
	return {
		result: {
			state: "opened",
			...(image ? { image: png } : {}),
			item: "work",
			partType: "text",
			kind: "pull_request",
			common: "pull_request",
			instructions: "",
			filterHelp: "",
			partTypes: {},
			relations: {},
			version: "revision",
			evidence: "receipt",
			content: [],
		},
		receipt: {
			id: "receipt",
			pin,
			query,
			scope: "text",
			status: "complete",
			omitted: [],
			matches: 0,
			total: 0,
			scanned: 0,
		},
		pages: [
			{
				id: "p",
				path: "page",
				partType: "text",
				partKey: "page",
				version: "revision",
				source: "s",
				revision: "r",
				receipt: "receipt",
				from: 1,
				to: 1,
				text,
				plain: text,
			},
		],
	};
}
function keep(body: object) {
	assert.ok("id" in body && "digest" in body && "part" in body && "text" in body);
	assert.ok(typeof body.part === "number" && typeof body.text === "string");
	continued.push("continued" in body ? body.continued : undefined);
	const pieces = kept.get(String(body.digest)) ?? [];
	pieces[body.part - 1] = body.text;
	kept.set(String(body.digest), pieces);
	return { id: body.id, digest: body.digest };
}
async function stop() {
	if (fault === "stop" && !interrupted) {
		interrupted = true;
		stopping = replace();
		await delay(6000);
	}
}
/** Java keeps an event that arrives again. It does not answer the event before the restart that the wait forces. */
function recordEvent(raw: string, body: object) {
	assert.ok("position" in body && "kind" in body && typeof body.kind === "string");
	assert.ok(typeof body.position === "number");
	if (body.position === received.length && received.length > 0) {
		assert.equal(raw, records.at(-1));
		return true;
	}
	assert.equal(body.position, received.length + 1);
	received.push(body.kind);
	records.push(raw);
	return fault !== "wait" || interrupted || !raw.includes('"waiting"');
}
async function refused(op: string, res: ServerResponse) {
	if (await interrupt(`before-${op}`)) {
		return true;
	}
	// Another worker holds the reservation once.
	if (fault !== "busy" || op !== "dispatch" || interrupted) {
		return false;
	}
	interrupted = true;
	res.statusCode = 503;
	res.end();
	return true;
}
const selector = z.strictObject({ author: z.string(), thread: z.string() });
const watch = z.object({ step: z.string(), cause: z.string(), until: z.iso.datetime(), selector });
const reach = z.object({
	id: z.string(),
	at: z.iso.datetime(),
	selector,
	payload: z.object({ kind: z.literal("reply"), pin: z.unknown() }),
});
const watches = new Map<string, z.infer<typeof watch>>();
const early = new Map<string, z.infer<typeof reach>>();
let pendingDelivery: Promise<void> | undefined;
async function deliver(step: string, id: string, payload: object, delayMs = 1) {
	await delay(delayMs);
	const body = {
		cause: { id, source: "moment", at: new Date().toISOString() },
		to: { kind: "run", id: run },
		event: { kind: "reached", step, payload },
	};
	const response = await fetch(`http://127.0.0.1:${host.port}/internal/runtime/event`, {
		method: "POST",
		headers,
		body: JSON.stringify({ op: "event", workspace: "17", key: step, body }),
	});
	assert.deepEqual(await response.json(), { ok: true, value: { position: 0 } });
}
function matches(request: z.infer<typeof watch>, candidate: z.infer<typeof reach>) {
	return (
		request.cause !== candidate.id &&
		request.selector.author === candidate.selector.author &&
		request.selector.thread === candidate.selector.thread
	);
}
async function register(body: object) {
	if (fault === "early") {
		await signal("before", "author", "thread");
	}
	const request = watch.parse(body);
	const { step, until } = request;
	watches.set(step, request);
	const winner = [...early.values()].find((e) => matches(request, e));
	if (fault === "timeout") {
		pendingDelivery = deliver(
			step,
			`timeout:${step}`,
			{ kind: "timeout" },
			Math.max(1, Date.parse(until) - Date.now()),
		);
	}
	return { registered: true, winner };
}
function observe(body: object, res: ServerResponse) {
	const event = reach.parse(body);
	const previous = early.get(event.id);
	if (previous && JSON.stringify(previous) !== JSON.stringify(event)) {
		return res.writeHead(409).end();
	}
	early.set(event.id, event);
	const steps = [...watches.values()].filter((w) => matches(w, event)).map((w) => w.step);
	if (steps[0] !== undefined) {
		pendingDelivery = deliver(steps[0], event.id, event.payload);
	}
	return res.end(JSON.stringify({ ok: true, value: { steps } }));
}
function writeKey(op: string, body: object) {
	const slot = op === "close" && "target" in body ? String(body.target) : op;
	const receipt =
		"attempt" in body && "call" in body ? JSON.stringify([slot, body.call, body.attempt]) : slot;
	return { slot, receipt };
}
function startPermission(body: object) {
	const input = z
		.strictObject({
			owner: z.strictObject({ kind: z.literal("run"), id: z.literal(run) }),
			digest: z.string().regex(/^[0-9a-f]{64}$/u),
		})
		.parse(body);
	starts.push(input.digest);
	assert.equal(starts[0], input.digest);
	const blocked = fault === "late-start" || (fault === "stopped-start" && starts.length > 1);
	return { accepted: !blocked };
}
function checkImage(raw: string, op: string, body: object) {
	if (image) {
		assert.ok(!raw.includes(png.data));
		if (op === "reserve") {
			assert.ok("maxInput" in body && Number(body.maxInput) > 40_960);
		}
	}
}
async function mock(req: IncomingMessage, res: ServerResponse) {
	let raw = "";
	for await (const part of req) {
		raw += part;
	}

	res.setHeader("Content-Type", "application/json");
	if (req.url === "/v1/chat/completions") {
		await completion(raw, res);
		return;
	}
	const { op, workspace, body } = parseRequest(raw);
	checkImage(raw, op, body);
	assert.equal(req.headers.authorization, headers.authorization);
	assert.equal(req.headers["x-runtime-owner"], headers["x-runtime-owner"]);
	assert.equal(workspace, "17");
	assert.equal(req.url, `/internal/runtime/${op}`);
	const { slot, receipt } = writeKey(op, body);
	if (refuseClose(slot, body, res)) {
		return;
	}
	const paid = ["reserve", "dispatch", "settle"].includes(op) || slot === "a";
	const prior = writes.get(receipt);
	if (paid) {
		if (await refused(op, res)) {
			return;
		}
		repeated(receipt, raw, op === "reserve" ? body : undefined);
	}
	const ok = (value: unknown) => res.end(JSON.stringify({ ok: true, value }));
	switch (op) {
		case "start": {
			return ok(startPermission(body));
		}
		case "watch": {
			return ok(await register(body));
		}
		case "reach": {
			return observe(body, res);
		}
		case "context": {
			if ("op" in body && body.op === "earlier") {
				earlierQuestions.push(body);
				return ok(earlierStep());
			}
			return ok({ state: "available", value: packageFor(body) });
		}
		case "open": {
			if (fault === "read-outage") {
				readAttempts.push(raw);
				res.writeHead(503).end();
				return;
			}

			assert.ok("input" in body);
			const query = { op, ...z.record(z.string(), z.unknown()).parse(body.input) };
			queries.push(query);
			return ok(page(query));
		}
		case "detail": {
			await (fault === "wait" ? waitingSeen.promise : undefined);
			return ok(keep(body));
		}
		case "record": {
			if (recordEvent(raw, body)) {
				ok({ position: received.length });
			}
			return;
		}
		default: {
			return payment(op, slot, body, prior, ok);
		}
	}
}
function checkCoverage(body: object & { target: string; reason: string }) {
	assert.ok("coverage" in body && Array.isArray(body.coverage));
	if (body.target === "a" && ["INVALID_ANSWER", "MET"].includes(body.reason)) {
		const agent: unknown = body.coverage.at(-1);
		assert.ok(
			typeof agent === "object" && agent !== null && "read" in agent && "presented" in agent,
		);
		assert.deepEqual(agent.presented, [{ source: "s", revision: "r", from: 1, to: 1 }]);
		assert.deepEqual(agent.read, agent.presented);
		assert.ok("observations" in agent);
		assert.deepEqual(agent.observations, judgment.evidence);
		assert.match(JSON.stringify(agent), /"id":"receipt"/u);
	}
	if (body.target === "b") {
		assert.equal(JSON.stringify(body.coverage).includes('receipt"'), false);
	}
}
function verifyRole(body: object) {
	if (nested) {
		assert.ok("version" in body && body.version === "child");
		assert.ok("role" in body && body.role === "independent");
	} else {
		assert.ok(!("version" in body));
	}
}
function accepted(body: object, prior: string | undefined) {
	assert.ok("target" in body && typeof body.target === "string");
	const result = "judgment" in body;
	if (result) {
		assert.deepEqual(body.judgment, judgment);
	}
	const reason = "reason" in body ? body.reason : "MET";
	assert.ok(typeof reason === "string");
	checkCoverage({ ...body, target: body.target, reason });
	if (prior === undefined) {
		calls.push(`${body.target}=${reason}`);
	}
	return result ? { ...body, id: "immutable-result" } : body;
}
async function admit(body: object) {
	if (fault === "overlap") {
		callbacks += 1;
		peakCallbacks = Math.max(peakCallbacks, callbacks);
		await delay(5);
		callbacks -= 1;
	}

	verifyRole(body);
	assert.ok("call" in body && typeof body.call === "string");
	reservations.add(body.call);
	if (wide) {
		if (active.size >= room) {
			waitingForPool.add(body.call);
			return false;
		}
		active.add(body.call);
		peak = Math.max(peak, active.size);
	}
	return true;
}
async function settle(
	slot: string,
	body: object,
	prior: string | undefined,
	ok: (value: unknown) => ServerResponse,
) {
	assert.ok("end" in body && typeof body.end === "string");
	if (fault?.startsWith("throttled") === true && body.end === "failed") {
		// A refused request did no work: the settlement carries the pause and no usage.
		assert.ok("cooldownMs" in body && body.cooldownMs === 1000 && !("usage" in body));
		paused.push(slot);
	}
	if (wide) {
		assert.ok("call" in body && typeof body.call === "string" && active.delete(body.call));
	}
	if (prior === undefined) {
		calls.push(body.end);
	}
	if (await interrupt("after-settle")) {
		return;
	}
	return ok({ recorded: true });
}
async function payment(
	op: string,
	slot: string,
	body: object,
	prior: string | undefined,
	ok: (value: unknown) => ServerResponse,
) {
	switch (op) {
		case "reserve": {
			if (!(await admit(body))) {
				return ok({
					state: "waiting",
					retryAt: new Date(Date.now() + retryDelay).toISOString(),
				});
			}
			if (prior === undefined) {
				calls.push(op);
			}
			if (await interrupt(`after-${op}`)) {
				return;
			}
			return ok({
				state: "granted",
				lease: "lease",
				expires: new Date(Date.now() + 60_000).toISOString(),
				binding: { id: "instance:17", digest: digest("test") },
				maxOutput: 8192,
			});
		}
		case "dispatch": {
			if (prior === undefined) {
				calls.push(op);
			}
			if (await interrupt(`after-${op}`)) {
				return;
			}
			return ok({ state: prior === undefined ? "send" : "reconcile" });
		}
		case "settle": {
			return settle(slot, body, prior, ok);
		}
		case "close": {
			const closure = accepted(body, prior);
			if (slot === "a" && (await interrupt("after-close"))) {
				return;
			}
			return ok(
				fault === "trial"
					? { kind: "trial", report: { id: slot, digest: digest(JSON.stringify(closure)) } }
					: { kind: "official", closure },
			);
		}
		default: {
			assert.fail("unknown request");
		}
	}
}
const failures: Error[] = [];
const paused: string[] = [];
async function handle(req: IncomingMessage, res: ServerResponse) {
	try {
		await mock(req, res);
	} catch (error) {
		failures.push(error instanceof Error ? error : new Error("mock failed"));
		res.destroy();
	}
}
using disk = mkdtempDisposableSync(path.join(tmpdir(), "review-state-"));
await using workers = new Workers();
const config = `smoke-${run}`;
writeFileSync(
	`dist/${config}.capnp`,
	readFileSync("dist/engine.capnp", "utf8").replace(
		/\(name="provider",network=.*\),/u,
		`(name="provider",external=(address="127.0.0.1:${callback}",http=())),`,
	),
);
workers.defer(() => unlinkSync(`dist/${config}.capnp`));
const executor =
	platform === "darwin" || fault === "sibling"
		? await workers.serve("loader")
		: await workers.supervise();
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
			MODEL_BINDINGS: JSON.stringify({
				"instance:17": {
					model: "test",
					imageTokens: image ? 40_960 : undefined,
					url: "https://provider/v1/chat/completions",
				},
			}),
		},
	);
let host = await engine();
async function post(body: unknown, auth = headers) {
	const r = await answered(async () =>
		fetch(`http://127.0.0.1:${host.port}/internal/runtime/start`, {
			method: "POST",
			headers: auth,
			body: JSON.stringify({ op: "start", key: run, workspace: "17", body }),
		}),
	);
	return r.json();
}
async function signal(id: string, author: string, thread: string) {
	const event = {
		op: "event",
		workspace: "17",
		key: id,
		body: {
			cause: { id, source: "work", at: later },
			to: { kind: "run", id: run },
			event: { kind: "reply", pin: { ...pin, asOf: later } },
		},
	};
	const response = await fetch(`http://127.0.0.1:${host.port}/internal/runtime/event`, {
		method: "POST",
		headers: { ...headers, "x-runtime-thread": thread, "x-runtime-author": author },
		body: JSON.stringify(event),
	});
	return response.json();
}
async function control(
	op: string,
	id = run,
	generation = 1,
	principal = "system",
	audience = "PERSONAL",
) {
	const req = await answered(async () =>
		fetch(`http://127.0.0.1:${host.port}/internal/runtime/control`, {
			method: "POST",
			headers: {
				...headers,
				"x-runtime-principal": principal,
				"x-runtime-owner": `run:${id}`,
				"x-runtime-generation": String(generation),
				"x-runtime-audience": audience,
			},
			body: JSON.stringify({
				op: "control",
				workspace: "17",
				key: op,
				body: { owner: { kind: "run", id }, op, generation },
			}),
		}),
	);
	return req.json();
}
async function erasure() {
	const personal = ["sample detail", "account:7"];
	await workers.holds(personal);
	const absent = { ok: true, value: { state: "absent" } };
	const denied = { ok: false, reason: "denied" };
	for (const op of ["status", "stop", "revoke"]) {
		assert.deepEqual(await control(op), denied);
	}
	assert.deepEqual(await post(assignment, { ...headers, "x-runtime-principal": "system" }), denied);
	assert.deepEqual(await control("erase", run, 1, "account:8"), denied);
	assert.deepEqual(await control("erase", run, 1, "system", "BOARD"), denied);
	assert.deepEqual(await control("erase", run, 2), { ok: false, reason: "denied" });
	assert.deepEqual(await control("erase"), absent);
	assert.deepEqual(await control("erase"), absent);
	assert.deepEqual(await post(assignment), { ok: false, reason: "gone" });
	await workers.forgets(personal);
	const late = randomUUID();
	assert.deepEqual(await control("erase", late), absent);
	const req = await fetch(`http://127.0.0.1:${host.port}/internal/runtime/start`, {
		method: "POST",
		headers: { ...headers, "x-runtime-owner": `run:${late}` },
		body: JSON.stringify({
			op: "start",
			workspace: "17",
			key: late,
			body: { ...assignment, run: late },
		}),
	});
	assert.deepEqual(await req.json(), { ok: false, reason: "gone" });
}
async function wake() {
	await waitFor("the waiting event", () => records.some((r) => r.includes('"waiting"')));
	// The text of the log is kept, and its last event waits behind the unanswered one. After the
	// restart the kept text is there at once, so the two steps finish in the other order.
	waitingSeen.resolve(null);
	await waitFor("the saved detail", () => kept.size > 0);
	await interrupt("wait");
	assert.deepEqual(await signal("e1", "other", "thread"), { ok: true, value: { position: 0 } });
	assert.deepEqual(await signal("e2", "author", "other"), { ok: true, value: { position: 0 } });
	assert.deepEqual(await signal("e2", "author", "other"), { ok: true, value: { position: 0 } });
	assert.deepEqual(await signal("e2", "author", "thread"), { ok: false, reason: "conflict" });
	assert.ok(!received.includes("end"));
	assert.deepEqual(await signal("e3", "author", "thread"), { ok: true, value: { position: 0 } });
}
function inspectDetails() {
	for (const [hash, pieces] of kept) {
		assert.equal(digest(pieces.join("")), hash);
		assert.ok(records.some((r) => r.includes(hash)));
	}
	const details = [...kept.values()].map((pieces) => pieces.join(""));
	if (fault === "timeout") {
		assert.deepEqual(details, ["sample detail"]);
		return;
	}
	assert.ok(details.some((text) => text.startsWith('{"kind":"read"') && text.includes(long)));
	const turns = details.find((text) => text.startsWith('{"kind":"agent"'));
	assert.match(turns ?? "", /"turns":\[\{"instructions":".*Check\..*","answer":"/u);
}
async function compileDraft() {
	const owner = "workflow:check";
	async function compile(code: string, principal = "account:7", declarations?: object) {
		const response = await fetch(`http://127.0.0.1:${host.port}/internal/runtime/compile`, {
			method: "POST",
			headers: { ...headers, "x-runtime-principal": principal, "x-runtime-owner": owner },
			body: JSON.stringify({
				op: "compile",
				workspace: "17",
				key: "check",
				body: { workflow: "check", source: code, declarations },
			}),
		});
		return response.json();
	}
	const draft =
		'export const meta={name:"Check",inputs:[],roles:{}}; throw Error("must not execute"); export default async ({log}) => log("one","ok")';
	assert.deepEqual(await compile(draft, "system"), { ok: false, reason: "denied" });
	assert.match(JSON.stringify(await compile("!")), /"diagnostic":"workflow.ts:1:/u);
	const declarations = { inputs: [], roles: [], kinds: [], partTypes: ["comment"], relations: [] };
	const read = draft.replace('log("one","ok")', 'kit.open({item,partType:"ci_job"})');
	assert.match(
		JSON.stringify(await compile(read, "account:7", declarations)),
		/workflow.ts:1: .*ci_job.*comment/u,
	);
	const result = await compile(draft);
	assert.match(JSON.stringify(result), /"nodes":\["one"\]/u);
}
async function expiry() {
	await waitFor("the watch and saved detail", () => watches.size > 0 && kept.size > 0);
	assert.deepEqual(await signal("e1", "late-author", "thread"), {
		ok: true,
		value: { position: 0 },
	});
	const copies = ["sample detail"];
	await workers.forgets(["late-author"]);
	await workers.holds(copies);
	// A running workflow can still accept a reply six weeks after it started.
	assert.equal(watches.size, 1);
	assert.deepEqual(await signal("e3", "author", "thread"), { ok: true, value: { position: 0 } });
	await erasure();
}
async function lateStart() {
	if (fault === "late-start") {
		assert.deepEqual(await post(assignment), { ok: false, reason: "gone" });
		assert.equal(starts.length, 1);
	} else {
		assert.deepEqual(await post(assignment), { ok: true, value: { state: "queued" } });
		await waitFor("the second start check", () => starts.length >= 2);
		assert.equal(starts.length, 2);
		await delay(100);
		assert.deepEqual(await control("status"), { ok: true, value: { state: "canceled" } });
	}
	assert.deepEqual(received, []);
	assert.deepEqual(calls, []);
}
async function exercise() {
	if (fault === undefined) {
		// The liveness probe of the chart sends no token.
		const probe = await fetch(`http://127.0.0.1:${host.port}/`);
		assert.deepEqual([probe.status, await probe.json()], [200, { ok: false, reason: "denied" }]);
		await compileDraft();
	}
	assert.deepEqual(await post(assignment, { ...headers, "x-runtime-workspace": "18" }), {
		ok: false,
		reason: "denied",
	});
	assert.match(JSON.stringify(await post(assignment)), /"ok":true/u);
	assert.match(JSON.stringify(await post(assignment)), /"ok":true/u);
	assert.deepEqual(await post({ ...assignment, cause: { ...assignment.cause, id: "other" } }), {
		ok: false,
		reason: "conflict",
	});
	if (fault === "sibling") {
		await waitFor("the first decision", () => calls.includes("a=WITHHELD"));
		assert.deepEqual(calls, ["a=WITHHELD"]);
		executor.worker.kill("SIGKILL");
	}
	if (fault === "expired") {
		await expiry();
		return;
	}
	if (fault === "wait") {
		await wake();
	}
	await waitFor("the end event", () => received.includes("end"));
	if (failures[0]) {
		throw failures[0];
	}
	await stopping;
	await pendingDelivery;
	if (fault === "early") {
		assert.ok(!records.some((r) => r.includes('"waiting"')));
	}
	if (fault === "read-outage") {
		assert.equal(readAttempts.length, 5);
		assert.equal(new Set(readAttempts).size, 1);
		assert.deepEqual(calls.toSorted(), ["a=WORKFLOW_FAILED", "b=WORKFLOW_FAILED"]);
		return;
	}
	if (fault === "timeout") {
		inspectDetails();
		await erasure();
	}
	if (fault === "child") {
		assert.ok(records.some((r) => r.includes('"childRun"')));
	}
	if (fault === "trial") {
		assert.match(records.at(-1) ?? "", /"finished"/u);
	}
	assertCalls();
}

const paidCall = (end: string) => ["reserve", "dispatch", "model", end];
function assertCalls() {
	if (wide) {
		if (fault === "overlap") {
			assert.equal(peakCallbacks, 1, "Reserves for one review take the same database lock");
		}
		assert.equal(peak, room);
		assert.ok(waitingForPool.size >= firstBatch - room);
		assert.equal(reservations.size, requested);
		assert.equal(active.size, 0);
		assert.equal(calls.filter((c) => c === "model").length, requested);
		assert.deepEqual(
			calls.filter((c) => c.endsWith("=MET")).toSorted(),
			ids.map((id) => `${id}=MET`).toSorted(),
		);
	} else if (fault === "conflict") {
		assert.deepEqual(calls, ["conflict", "reserve", "dispatch", "model", "usable", "a=MET"]);
		assert.match(records.at(-1) ?? "", /"reason":"WORKFLOW_FAILED"/u);
	} else if (fault === "isolated") {
		assert.deepEqual(calls.toSorted(), ["a=WITHHELD", "b=WITHHELD"]);
	} else if (fault === "sibling") {
		assert.deepEqual(calls, ["a=WITHHELD", "b=RESOURCE_LIMIT"]);
	} else if (fault === "child-unbound" || fault === "child-missing") {
		assert.deepEqual(calls, [
			"b=WORKFLOW_FAILED",
			fault === "child-unbound" ? "a=MODEL_UNBOUND" : "a=UNAVAILABLE",
		]);
	} else if (fault === "limit") {
		assert.deepEqual(calls, ["b=WORKFLOW_FAILED", "a=RESOURCE_LIMIT"]);
	} else if (fault === "throttled-correction") {
		assert.deepEqual(calls, [
			"b=WORKFLOW_FAILED",
			...paidCall("usable"),
			...paidCall("failed"),
			...paidCall("usable"),
			"a=MET",
		]);
		assert.equal(paused.length, 1);
	} else if (rounds !== undefined) {
		assert.deepEqual(calls, [
			"b=WORKFLOW_FAILED",
			...Array.from({ length: rounds }, () => ["reserve", "dispatch", "model", "usable"]).flat(),
			fault === "stuck" ? "a=INVALID_ANSWER" : "a=MET",
		]);
		// The step asked Java for round one and round two of the same step in the earlier run.
		assert.equal(earlierQuestions.length, fault === "continues" ? 2 : 0);
		assert.equal(remembered, fault === "continues");
		// Java keeps the new text for the people of the one earlier text that the step read.
		assert.deepEqual(
			continued.filter((steps) => steps !== undefined),
			fault === "continues" ? [[z.object({ id: z.string() }).parse(earlierQuestions[0]).id]] : [],
		);
	} else if (waiting) {
		assert.ok(records.some((r) => r.includes(digest("sample detail"))));
		assert.ok(!records.some((r) => r.includes("sample detail")));
		assert.deepEqual(calls, [
			"b=WORKFLOW_FAILED",
			fault === "timeout" ? "a=WAIT_EXPIRED" : "a=INELIGIBLE",
		]);
	} else {
		assertModelCalls();
	}
}

// A stopping engine cancels a provider request after half of its stop time. The mock answers after six seconds.
const cut = fault === "stop" && Number(env.WORKERD_CLUSTER_STOP_TIMEOUT_MS ?? 8000) < 12_000;
function assertFinishedSteps() {
	inspectDetails();
	for (const operation of ["open", "agent"]) {
		const entry = records.find(
			(r) => r.includes(`"operation":"${operation}"`) && r.includes('"state":"finished"'),
		);
		assert.ok(entry !== undefined, `missing finished ${operation}`);
		const { body } = parseRequest(entry);
		assert.ok("progress" in body && body.progress !== null && typeof body.progress === "object");
		assert.ok("detail" in body.progress);
		if (operation === "agent") {
			assert.ok("calls" in body.progress);
			assert.deepEqual(body.progress.calls, [...reservations]);
		}
		assert.ok(!entry.includes("One."));
	}
	assert.deepEqual(queries, [
		{ op: "open", item: "work", partType: "text" },
		{ op: "open", item: "work", partType: "text", cursor: "other" },
	]);
}
function assertModelCalls() {
	if (
		fault !== undefined &&
		!image &&
		fault !== "known" &&
		fault !== "truncated" &&
		fault !== "throttled" &&
		fault !== "reject" &&
		fault !== "trial" &&
		!nested
	) {
		assert.ok(interrupted);
	}
	const uncertain = fault === "provider" || fault === "after-dispatch" || cut;
	if (fault === "throttled") {
		assert.equal(paused.length, 1);
		// The second attempt of the same call reserves again.
		const attempts = [...writes.keys()].filter((key) => key.startsWith('["reserve"'));
		assert.deepEqual(
			attempts.map((key) => z.tuple([z.string(), z.string(), z.int()]).parse(JSON.parse(key))[2]),
			[1, 2],
		);
	}
	if (fault === undefined) {
		assertFinishedSteps();
	}
	assert.deepEqual(calls, [
		"b=WORKFLOW_FAILED",
		...(failFirstCall ? ["reserve", "dispatch", "model", "failed"] : []),
		"reserve",
		"dispatch",
		...(fault === "after-dispatch" ? [] : ["model"]),
		uncertain ? "uncertain" : "usable",
		// A call whose answer was lost asks again, with a new reservation.
		...(uncertain ? ["reserve", "dispatch", "model", "usable"] : []),
		...(fault === "reject" ? ["rejected", "a=INVALID_ANSWER"] : ["a=MET"]),
	]);
}

if (fault === "late-start" || fault === "stopped-start") {
	await lateStart();
} else {
	await exercise();
}

function parseRequest(raw: string) {
	const packet: unknown = JSON.parse(raw);
	assert.ok(
		packet !== null &&
			typeof packet === "object" &&
			"op" in packet &&
			"workspace" in packet &&
			"body" in packet,
	);
	const { op, workspace, body } = packet;
	assert.ok(typeof op === "string" && body !== null && typeof body === "object");
	return { op, workspace, body };
}
