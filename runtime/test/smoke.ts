import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdirSync, writeFileSync, readFileSync } from "node:fs";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { env, execPath } from "node:process";
import { setTimeout as delay } from "node:timers/promises";

const token = randomBytes(32).toString("hex");
const digest = (s: string) => createHash("sha256").update(s).digest("hex");
const run = randomUUID();
const version = { id: "v", workflow: "w", digest: "" };
const source = `export default async ({targets,each,read,agent,answer})=>each("targets",targets,async target=>{
 if(target.id==="b")throw new Error("branch")
 const page=await read("read",{op:"source",scope:"record"})
 return agent("judge","Check.",{schema:answer,role:"judge",label:"Judge",target,evidence:[page]})
})`;
version.digest = digest(source);
const pin = {
	work: "work",
	revision: "revision",
	asOf: "2026-01-01T00:00:00Z",
	manifest: { id: "m", digest: "m" },
};
const targets = ["a", "b"].map((id) => ({
	id,
	practice: { key: "p", version: "1", name: "P", text: "Look.", required: [] },
	about: { kind: "work" },
}));
const assignment = {
	run,
	review: "rv",
	version,
	targets,
	pin,
	roles: { id: "roles", digest: "d" },
	dependencies: [],
	budget: "b",
	mode: "official",
};
const headers = {
	"content-type": "application/json",
	authorization: `Bearer ${token}`,
	"x-runtime-workspace": "17",
	"x-runtime-generation": "1",
	"x-runtime-principal": "system",
	"x-runtime-owner": `run:${run}`,
	"x-runtime-audience": "PERSONAL",
};
const received: string[] = [];
const calls: string[] = [];

async function mock(req: IncomingMessage, res: ServerResponse) {
	let raw = "";
	for await (const part of req) {
		raw += part;
	}

	res.setHeader("Content-Type", "application/json");
	if (req.url === "/v1/chat/completions") {
		calls.push("model");
		res.end(
			JSON.stringify({
				choices: [
					{
						finish_reason: "stop",
						message: { content: JSON.stringify({ kind: "unchecked", reason: "INELIGIBLE" }) },
					},
				],
				usage: { prompt_tokens: 12, completion_tokens: 10 },
			}),
		);
		return;
	}
	const { op, workspace, body } = parseRequest(raw);
	assert.equal(req.headers.authorization, headers.authorization);
	assert.equal(req.headers["x-runtime-owner"], headers["x-runtime-owner"]);
	assert.equal(workspace, "17");
	assert.equal(req.url, `/internal/runtime/${op}`);
	const ok = (value: unknown) => res.end(JSON.stringify({ ok: true, value }));
	switch (op) {
		case "context": {
			return ok({
				state: "available",
				value: {
					id: "v",
					digest: version.digest,
					source,
					nodes: ["targets", "read", "judge"],
					roles: ["judge"],
				},
			});
		}
		case "read": {
			assert.ok("query" in body);
			return ok({
				receipt: {
					id: "receipt",
					pin,
					query: body.query,
					scope: "record",
					status: "complete",
					omitted: [],
					matches: 0,
					total: 0,
					scanned: 0,
				},
				pages: [],
			});
		}
		case "record": {
			assert.ok("position" in body && "kind" in body && typeof body.kind === "string");
			assert.equal(body.position, received.length + 1);
			received.push(body.kind);

			return ok({ position: body.position });
		}
		case "reserve": {
			calls.push(op);
			return ok({
				state: "granted",
				lease: "lease",
				expires: new Date(Date.now() + 60_000).toISOString(),
				binding: { id: "instance:17", digest: digest("test") },
			});
		}
		case "dispatch": {
			calls.push(op);
			return ok({ state: "send" });
		}
		case "settle": {
			assert.ok("end" in body && typeof body.end === "string");
			calls.push(body.end);
			return ok({ recorded: true });
		}
		case "close": {
			assert.ok(
				"target" in body &&
					"reason" in body &&
					typeof body.target === "string" &&
					typeof body.reason === "string",
			);
			calls.push(`${body.target}=${body.reason}`);
			return ok({ kind: "official", closure: body });
		}
		default: {
			assert.fail("unknown request");
		}
	}
}
const server = createServer((req, res) => {
	void mock(req, res);
});
server.listen(18_621, "127.0.0.1");
const binary = env.WORKERD ?? "node_modules/.bin/workerd";
const disk = `state-${run}`;
mkdirSync(disk);
writeFileSync(
	"dist/smoke.capnp",
	readFileSync("dist/engine.capnp", "utf8").replace(
		/\(name="provider",network=.*\),/u,
		'(name="provider",external=(address="127.0.0.1:18621",http=())),',
	),
);
const engine = () =>
	spawn(
		binary,
		[
			"serve",
			"--experimental",
			"-I",
			"dist",
			"--socket-addr=h=127.0.0.1:18620",
			"--external-addr=java=127.0.0.1:18621",
			"--external-addr=executor=127.0.0.1:18622",
			`--directory-path=state=${disk}`,
			"dist/smoke.capnp",
		],
		{
			stdio: "inherit",
			env: {
				HEPHAESTUS_RUNTIME_TOKEN: token,
				MODEL_BINDINGS: JSON.stringify({
					"instance:17": { model: "test", url: "https://provider/v1/chat/completions" },
				}),
			},
		},
	);
const executor = spawn(execPath, ["supervisor.ts"], {
	stdio: "inherit",
	env: { ...env, PORT: "18622", WORKERD: binary },
});
const host = engine();
async function post(body: unknown, auth = headers) {
	const r = await fetch("http://127.0.0.1:18620/internal/runtime/start", {
		method: "POST",
		headers: auth,
		body: JSON.stringify({ op: "start", key: run, workspace: "17", body }),
	});
	return r.json();
}
try {
	await once(host, "spawn");
	await delay(500);
	assert.deepEqual(await post(assignment, { ...headers, "x-runtime-workspace": "18" }), {
		ok: false,
		reason: "denied",
	});
	assert.match(JSON.stringify(await post(assignment)), /"ok":true/u);
	assert.match(JSON.stringify(await post(assignment)), /"ok":true/u);
	assert.deepEqual(await post({ ...assignment, budget: "other" }), {
		ok: false,
		reason: "conflict",
	});
	for (let n = 0; n < 150 && !received.includes("end"); n += 1) {
		await delay(100);
	}
	console.log(received, calls);
	assert.ok(received.includes("end"));
	assert.deepEqual(calls, [
		"reserve",
		"dispatch",
		"model",
		"usable",
		"a=INELIGIBLE",
		"b=WORKFLOW_FAILED",
	]);
} finally {
	host.kill();
	executor.kill();
	server.close();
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
