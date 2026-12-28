/**
 * The sandbox footprint benchmark: what a practice review sandbox uses, measured, not assumed.
 *
 * It runs one review container from the agent image with the review SandboxTemplate's file systems
 * (disk volumes for /workspace and /tmp, a read-only root) and its limits from the chart's values,
 * against a stand-in gateway in this process. The gateway serves a workspace that
 * `ReviewFootprintStagingLiveTest` staged with the real adapter, the bundled practices and a real
 * repository change. Only the model is a stand-in: it answers each turn with reads, searches and
 * Git commands on the reviewed repository, then a result, after a set latency.
 *
 * A privileged sampler container reads each sandbox's cgroup (memory.current, memory.peak,
 * memory.stat, cpu.stat, pids.current) and the RSS of each of its processes, every 250 ms. cgroup v2
 * uses the same counters on Docker and Kubernetes. Placement and node overhead require a cluster run.
 *
 *   node scripts/sandbox-footprint.ts --stage <dir> [--image <ref>] [--reviews <n>] [--memory 3g]
 *     [--cpus 1] [--tool-calls <n>] [--latency-ms 1500] [--node-options "--max-old-space-size=256"]
 *     [--work <dir>] [--out <file>]
 *
 * `--memory` and `--cpus` override the review template's limits for a trial.
 *
 * The work directory receives the container logs, `samples.jsonl` and, without `--out`,
 * `footprint.json`. The run exits 1 unless its verdict shows that every review was measured.
 * Reads default to at most 12 calls, leaving two staged model calls for submission and completion.
 */
import { spawn, type ChildProcess } from "node:child_process";
import { createHash, randomUUID } from "node:crypto";
import { once } from "node:events";
import { createReadStream, createWriteStream } from "node:fs";
import { mkdir, mkdtemp, readdir, readFile, rm, stat, writeFile } from "node:fs/promises";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { isIPv4 } from "node:net";
import { cpus, loadavg, tmpdir } from "node:os";
import path from "node:path";
import { createInterface } from "node:readline";
import { pipeline } from "node:stream/promises";
import { setTimeout as sleep } from "node:timers/promises";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";
import { constants as zlibConstants, createGzip } from "node:zlib";

import { asRecord, asString, asStringArray, isRecord, parseJson } from "./lib/json.ts";
import { exitStatus, output, run, succeeds } from "./lib/process.ts";
import {
	BUDGETS,
	chartReviewLimits,
	DISK_VOLUMES,
	footprintReadCalls,
	largest,
	parseSample,
	positiveInteger,
	REPORT_MAP_LIMIT,
	SAMPLE_MS,
	templateFlags,
	verdict,
	type Sample,
} from "./lib/sandbox-footprint-report.ts";
import { percentile } from "./lib/statistics.ts";

const { values: options } = parseArgs({
	options: {
		stage: { type: "string" },
		image: { type: "string", default: "hephaestus-footprint/agent:bench" },
		reviews: { type: "string", default: "1" },
		memory: { type: "string" },
		cpus: { type: "string" },
		"tool-calls": { type: "string" },
		/** Whole-checkout searches that the stand-in model runs, comma-separated, before its reads. */
		searches: { type: "string", default: "" },
		"latency-ms": { type: "string", default: "1500" },
		"work-seconds": { type: "string", default: "1500" },
		"budget-seconds": { type: "string", default: "1200" },
		"node-options": { type: "string", default: "" },
		label: { type: "string", default: "baseline" },
		work: { type: "string" },
		out: { type: "string" },
	},
});

const stage = path.resolve(required(options.stage, "--stage"));
const { image } = options;
const reviews = positiveInteger(options.reviews, "--reviews");
const searches = options.searches === "" ? [] : options.searches.split(",");
const latencyMs = positiveInteger(options["latency-ms"], "--latency-ms");
const workSeconds = positiveInteger(options["work-seconds"], "--work-seconds");
const budgetSeconds = positiveInteger(options["budget-seconds"], "--budget-seconds");
const runId = `fp-${randomUUID().slice(0, 8)}`;
const templateLimits = await chartReviewLimits();
const limits = {
	memory: options.memory ?? templateLimits.memory,
	cpus: options.cpus ?? templateLimits.cpus,
};
const RLIMITS = ["/usr/bin/prlimit", "--nofile=1024:1024", "--core=0:0", "--"];
const REPO = "/workspace/repos/reviewed";

function required(value: string | undefined, name: string): string {
	if (value === undefined || value === "") {
		throw new Error(`${name} is required`);
	}
	return value;
}

// ---------------------------------------------------------------- staged workspace

const spec = asRecord(parseJson(await readFile(`${stage}.spec.json`, "utf8")), "spec");
const specEnvironment = asRecord(spec.environment, "spec.environment");
const toolCalls = footprintReadCalls(
	asString(specEnvironment.PI_PRACTICE_MODEL_CALLS, "PI_PRACTICE_MODEL_CALLS"),
	options["tool-calls"],
);
const change = asRecord(
	parseJson(await readFile(path.join(stage, "context/change.json"), "utf8")),
	"change",
);
const baseSha = asString(change.base_sha, "base_sha");
const headSha = asString(change.head_sha, "head_sha");
const repoFiles = await readableFiles();
async function readableFiles(): Promise<string[]> {
	const listing = await output("git", ["-C", path.join(stage, "repos/reviewed"), "ls-files", "-z"]);
	const files: string[] = [];
	for (const file of listing.split("\0").filter(Boolean)) {
		const stats = await stat(path.join(stage, "repos/reviewed", file)).catch(() => null);
		const size = stats?.size ?? 0;
		if (
			size > 1024 &&
			size < 64 * 1024 &&
			/\.(?<extension>java|kt|swift|ts|tsx|js|py|go|rs|md|ya?ml|json)$/u.test(file)
		) {
			files.push(file);
		}
	}
	return files;
}

const keys = asStringArray(spec.practices, "spec.practices");
const practices = keys.length;

const work = await workDirectory(options.work);
const archive = path.join(work, "workspace.tar.gz");

async function workDirectory(dir: string | undefined): Promise<string> {
	if (dir === undefined) {
		return mkdtemp(path.join(tmpdir(), `${runId}-`));
	}
	const resolved = path.resolve(dir);
	await mkdir(resolved, { recursive: true });
	const present = await readdir(resolved);
	if (present.length > 0) {
		throw new Error(`--work ${resolved} must be empty or absent`);
	}
	return resolved;
}

/** Writes the staged workspace as the archive that the gateway serves; returns its size. */
async function packWorkspace(): Promise<number> {
	// Keep the shipped review workflow and give each practice exactly one agent to measure.
	const input = asRecord(
		parseJson(await readFile(path.join(stage, "review.json"), "utf8")),
		"review",
	);
	const workflow = `import { agent, result } from "@hephaestus/workflow";
 export const meta = {name:"Footprint", phases:[]};
 export default async ({practices}) => [await agent(practices[0].text, {schema:result})];`;
	input.workflows = {
		default: {
			digest: createHash("sha256").update(workflow).digest("hex"),
			files: { "workflow.ts": workflow },
		},
	};
	input.deadline = Date.now() + Math.min(budgetSeconds, workSeconds) * 1000;
	const settings = asRecord(input.limits, "limits");
	settings.agentsAtOnce = positiveInteger(
		asString(specEnvironment.PI_SESSION_LIMIT, "PI_SESSION_LIMIT"),
		"PI_SESSION_LIMIT",
	);
	settings.modelCallsOfAgent = Number(specEnvironment.PI_PRACTICE_MODEL_CALLS);
	await writeFile(path.join(work, "review.json"), JSON.stringify(input));
	const listing = await output("ls", ["-A", stage]);
	const entries = listing.split("\n").filter(Boolean);
	// The image's GNU tar writes the archive as the gateway does: plain relative names, no host metadata.
	const tar = spawn("docker", [
		"run",
		"--rm",
		"-v",
		`${stage}:/src:ro`,
		"-v",
		`${work}/review.json:/src/review.json:ro`,
		"-w",
		"/src",
		"--entrypoint",
		"tar",
		image,
		"--create",
		"--format=gnu",
		"--file",
		"-",
		...entries,
	]);
	tar.stderr.pipe(process.stderr);
	await Promise.all([
		once(tar, "exit"),
		pipeline(
			tar.stdout,
			createGzip({ level: zlibConstants.Z_BEST_SPEED }),
			createWriteStream(archive),
		),
	]);
	if (tar.exitCode !== 0) {
		throw new Error(`tar exited with ${exitStatus(tar.exitCode, tar.signalCode)}`);
	}
	const { size } = await stat(archive);
	return size;
}

// ---------------------------------------------------------------- stand-in gateway and model

interface ModelStats {
	calls: number;
	toolCalls: number;
	submits: number;
	promptBytesMax: number;
}
const modelStats: ModelStats = { calls: 0, toolCalls: 0, submits: 0, promptBytesMax: 0 };
const sessions = new Map<string, Set<string>>();
const finished = new Set<string>();

async function body(request: IncomingMessage): Promise<Buffer> {
	const chunks: Buffer[] = [];
	for await (const part of request) {
		chunks.push(Buffer.isBuffer(part) ? part : Buffer.from(String(part)));
	}
	return Buffer.concat(chunks);
}

/** One deterministic next step from what the conversation already holds: read, search, Git, then the result. */
function nextStep(
	messages: unknown[],
	tools: string[],
	seed: number,
): { name: string; args: unknown } | null {
	const done = messages.filter(
		(m) => isRecord(m) && m.role === "assistant" && Array.isArray(m.tool_calls),
	).length;
	const has = (name: string) => tools.includes(name);
	// A model follows the runner's steering. A user message after its first call is a steer, such as the nudge to
	// record the result before the practice's input-token budget ends, so it submits instead of exploring further.
	const firstCall = messages.findIndex((m) => isRecord(m) && m.role === "assistant");
	const steered =
		firstCall !== -1 && messages.slice(firstCall).some((m) => isRecord(m) && m.role === "user");
	const search = steered ? undefined : searches[done - 1];
	if (search !== undefined && has("grep")) {
		return { name: "grep", args: { pattern: search, path: REPO } };
	}
	if (!steered && done < toolCalls && (has("read") || has("bash"))) {
		const pick = repoFiles[(seed + done * 7) % Math.max(1, repoFiles.length)] ?? "README.md";
		const commands = [
			`rg -n --max-count 40 "TODO|FIXME|catch|password|secret|token|print" ${REPO} | head -400`,
			`git -C ${REPO} log --stat -n 30 --format=medium`,
			`git -C ${REPO} diff ${baseSha} ${headSha} | head -3000`,
			`git -C ${REPO} log --oneline --all | wc -l && rg --files ${REPO} | wc -l`,
			`git -C ${REPO} blame -w ${headSha} -- ${pick} | head -300`,
		];
		// Read the change before the source files.
		if (done === 0 && has("read")) {
			return { name: "read", args: { path: "context/change.json" } };
		}
		if (has("read") && (done % 2 === 1 || !has("bash"))) {
			return { name: "read", args: { path: `${REPO}/${pick}` } };
		}
		return { name: "bash", args: { command: commands[done % commands.length] } };
	}
	if (has("answer") && done < toolCalls + 3) {
		return {
			name: "answer",
			args: {
				answer: {
					outcome: "COULD_NOT_DETERMINE",
					reason: "The benchmark does not judge the practice.",
					open: [
						{ question: "Does the change meet the practice?", settledBy: "A practice assessment." },
					],
				},
			},
		};
	}
	return null;
}

function chunk(
	response: ServerResponse,
	model: string,
	delta: unknown,
	finish: string | null,
	usage?: unknown,
) {
	const payload = {
		id: "fp",
		object: "chat.completion.chunk",
		created: Math.floor(Date.now() / 1000),
		model,
		choices: [{ index: 0, delta, finish_reason: finish }],
		...(usage === undefined ? {} : { usage }),
	};
	response.write(`data: ${JSON.stringify(payload)}\n\n`);
}

async function completions(request: IncomingMessage, response: ServerResponse) {
	const raw = await body(request);
	const requestBody = asRecord(parseJson(raw.toString("utf8")), "completion request");
	const messages = Array.isArray(requestBody.messages) ? requestBody.messages : [];
	const tools = (Array.isArray(requestBody.tools) ? requestBody.tools : []).flatMap((tool) =>
		isRecord(tool) && isRecord(tool.function) && typeof tool.function.name === "string"
			? [tool.function.name]
			: [],
	);
	const model = typeof requestBody.model === "string" ? requestBody.model : "footprint-model";
	modelStats.calls += 1;
	modelStats.promptBytesMax = Math.max(modelStats.promptBytesMax, raw.length);
	const seed = createHash("sha256")
		.update(JSON.stringify(messages[0] ?? ""))
		.digest()
		.readUInt32BE(0);
	const step = nextStep(messages, tools, seed);
	if (step?.name === "answer") {
		modelStats.submits += 1;
	} else if (step !== null) {
		modelStats.toolCalls += 1;
	}
	const usage = {
		prompt_tokens: Math.ceil(raw.length / 4),
		completion_tokens: 400,
		total_tokens: Math.ceil(raw.length / 4) + 400,
	};
	// A model's reasoning before it acts: about 2 KB of text per turn.
	const text = "I check the change against the practice and read what it touches next. ".repeat(28);
	await sleep(latencyMs);
	if (requestBody.stream !== true) {
		const message =
			step === null
				? { role: "assistant", content: text }
				: {
						role: "assistant",
						content: text,
						tool_calls: [
							{
								id: `call_${randomUUID()}`,
								type: "function",
								function: { name: step.name, arguments: JSON.stringify(step.args) },
							},
						],
					};
		response.writeHead(200, { "content-type": "application/json" });
		response.end(
			JSON.stringify({
				id: "fp",
				object: "chat.completion",
				created: Math.floor(Date.now() / 1000),
				model,
				choices: [{ index: 0, message, finish_reason: step === null ? "stop" : "tool_calls" }],
				usage,
			}),
		);
		return;
	}
	response.writeHead(200, { "content-type": "text/event-stream", "cache-control": "no-cache" });
	chunk(response, model, { role: "assistant", content: text }, null);
	if (step !== null) {
		chunk(
			response,
			model,
			{
				tool_calls: [
					{
						index: 0,
						id: `call_${randomUUID()}`,
						type: "function",
						function: { name: step.name, arguments: JSON.stringify(step.args) },
					},
				],
			},
			null,
		);
	}
	chunk(response, model, {}, step === null ? "stop" : "tool_calls", usage);
	response.end("data: [DONE]\n\n");
}

async function serveRuntime(request: IncomingMessage, response: ServerResponse, route: string) {
	if (request.method === "GET" && route === "") {
		response.writeHead(200, { "content-type": "application/json" });
		response.end(JSON.stringify({ protocolVersion: 4, workspaceByteBudget: 512 * 1024 * 1024 }));
	} else if (request.method === "GET" && route === "/workspace") {
		const { size } = await stat(archive);
		response.writeHead(200, {
			"content-type": "application/gzip",
			"content-length": String(size),
		});
		createReadStream(archive).pipe(response);
	} else {
		response.writeHead(404).end();
	}
}

async function endCall(request: IncomingMessage, response: ServerResponse) {
	const bytes = await body(request);
	const end = bytes.length === 0 ? undefined : parseJson(bytes.toString("utf8"));
	if (isRecord(end) && "answer" in end) {
		const stored = { value: end.answer, facts: end.facts, did: end.did, tokens: end.tokens ?? 0 };
		response.writeHead(200, { "content-type": "application/json" }).end(JSON.stringify(stored));
	} else {
		response.writeHead(204).end();
	}
}

async function serve(request: IncomingMessage, response: ServerResponse) {
	const url = new URL(request.url ?? "/", "http://gateway");
	const id = request.headers["x-agent-run"];
	const saved = typeof id === "string" ? sessions.get(id) : undefined;
	if (
		saved === undefined ||
		(!url.pathname.startsWith(`/internal/agent/runs/${String(id)}/`) &&
			url.pathname !== "/internal/llm/chat/completions")
	) {
		response.writeHead(404).end();
		return;
	}
	const route = url.pathname.slice(`/internal/agent/runs/${String(id)}/`.length);
	const json = (value: unknown) =>
		response.writeHead(200, { "content-type": "application/json" }).end(JSON.stringify(value));
	try {
		if (route === "runtime" || route === "runtime/workspace") {
			await serveRuntime(request, response, route.slice("runtime".length));
		} else if (route === "review/calls") {
			await body(request);
			json({ id: randomUUID() });
		} else if (route.startsWith("review/calls/")) {
			await endCall(request, response);
		} else if (route.startsWith("review/results/")) {
			const bytes = await body(request);
			const result = asRecord(parseJson(bytes.toString("utf8")), "practice result");
			const key = decodeURIComponent(route.slice("review/results/".length));
			if (!keys.includes(key) || !Array.isArray(result.results) || result.results.length !== 1) {
				response.writeHead(422).end();
				return;
			}
			saved.add(key);
			response.writeHead(204).end();
		} else if (route === "review/end") {
			if (saved.size === practices) {
				finished.add(String(id));
			}
			response.writeHead(204).end();
		} else if (request.method === "POST" && url.pathname.endsWith("/chat/completions")) {
			await completions(request, response);
		} else {
			console.error(`gateway: unknown ${String(request.method)} ${url.pathname}`);
			response.writeHead(404).end();
		}
	} catch (error) {
		console.error(error);
		if (!response.headersSent) {
			response.writeHead(500);
		}
		response.end();
	}
}

const server = createServer((request, response) => {
	void serve(request, response);
});

let fixtureGateway: string | undefined;
let fixtureNetwork: string | undefined;

function gatewayUrl(): string {
	if (fixtureGateway !== undefined) {
		return fixtureGateway;
	}
	const address = server.address();
	if (address === null || typeof address === "string") {
		throw new Error("The stand-in gateway has no TCP port");
	}
	return `http://host.docker.internal:${address.port}`;
}

/**
 * The fixture stays on a private container network. A Unix socket joins its gateway to this process
 * without exposing repository archives on a host interface or depending on host firewall policy.
 */
async function startGateway(): Promise<void> {
	if (process.platform !== "linux") {
		server.listen(0, "127.0.0.1");
		await once(server, "listening");
		return;
	}
	server.listen({ path: path.join(benchDir, "gateway.sock"), writableAll: true });
	await once(server, "listening");
	fixtureNetwork = `${runId}-network`;
	await run("docker", ["network", "create", "--internal", fixtureNetwork], { stdout: "ignore" });
	const created = await output("docker", [
		"run",
		"-d",
		"--name",
		`${runId}-gateway`,
		"--network",
		fixtureNetwork,
		"--read-only",
		"--cap-drop",
		"ALL",
		"--security-opt",
		"no-new-privileges",
		"-v",
		`${benchDir}:/bench:ro`,
		"alpine/socat@sha256:c5a091e1e735a90aa941a5828529dbe6c6157407a8047a9aa473faa133361b82",
		"TCP-LISTEN:8080,fork,reuseaddr",
		"UNIX-CONNECT:/bench/gateway.sock",
	]);
	const id = created.trim();
	const inspected = await output("docker", [
		"inspect",
		"--format",
		"{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}",
		id,
	]);
	const address = inspected.trim();
	if (!isIPv4(address)) {
		throw new Error("The fixture gateway has no IPv4 address");
	}
	fixtureGateway = `http://${address}:8080`;
}

function errorMessage(error: unknown): string {
	return error instanceof Error ? error.message : String(error);
}

// ---------------------------------------------------------------- sampler

/** The sampler's source, mounted into its container: Node there runs a `.ts` file as it is. */
const SAMPLER = fileURLToPath(new URL("sandbox-footprint-sampler.ts", import.meta.url));

const benchDir = path.join(work, "bench");
const idsFile = path.join(benchDir, "ids");
const watched: string[] = [];
async function watch(label: string, id: string) {
	watched.push(`${label} ${id}`);
	await writeFile(idsFile, `${watched.join("\n")}\n`);
}

const samples: Sample[] = [];
/** Lines the report cannot read: they fail the verdict instead of vanishing. */
const malformed: string[] = [];
/** What stopped the run or a review before it ended: each fails the verdict. */
const failures: string[] = [];

function startSampler(): ChildProcess {
	const sampler = spawn("docker", [
		"run",
		"--rm",
		"--name",
		`${runId}-sampler`,
		"--privileged",
		"--pid=host",
		"--cgroupns=host",
		"--user",
		"0",
		"-v",
		"/sys/fs/cgroup:/sys/fs/cgroup:ro",
		"-v",
		`${benchDir}:/bench:ro`,
		"-v",
		`${SAMPLER}:/sampler.ts:ro`,
		"--entrypoint",
		"node",
		image,
		"/sampler.ts",
		String(SAMPLE_MS),
	]);
	sampler.once("error", (error) => {
		failures.push(`the sampler did not start: ${error.message}`);
	});
	sampler.stderr.pipe(process.stderr);
	const lines = createInterface({ input: sampler.stdout });
	let lastLine = "";
	lines.on("line", (line) => {
		lastLine = line;
		const sample = parseSample(line);
		if (sample === null) {
			malformed.push(line);
		} else {
			samples.push(sample);
		}
	});
	// Stopping the sampler can cut its last write short; that line is not a reading error.
	samplerClosed = (async () => {
		await once(lines, "close");
		// A readable line never equals an unreadable one, so this drops only an unreadable last line.
		if (lastLine !== "" && malformed.at(-1) === lastLine) {
			malformed.pop();
		}
	})();
	return sampler;
}

// ---------------------------------------------------------------- one review

interface ReviewRun {
	index: number;
	runtimeExit: number;
	runtimeMs: number;
	startMs: number;
	diskBytes: Record<string, number>;
	finished: boolean;
	log: string;
}

/** What the run created in Docker and has not removed yet, for the cleanup after a failure. */
const containers = new Set<string>();
const volumesCreated = new Set<string>();

// The benchmark supplies the one lease directly. The image's review kind downloads the archive and runs the host.
const measure = `
import { runWorkflowReview } from "/opt/pi-sdk/review-kind.js";
const [url,runId,seconds] = process.argv.slice(1);
const result = await runWorkflowReview({
 assignment: {runId,epoch:1,kind:"REVIEW",deadline:null,leasedUntil:Date.now()+Number(seconds)*1000},
 gateway:{url,headers:{authorization:"Bearer footprint-token","x-agent-run":runId,"x-agent-epoch":"1"}},
 signal:AbortSignal.timeout(Number(seconds)*1000)
});
if(result.leaseLost || result.outcome!=="completed"){
 console.error(result.cause ?? "Review did not complete");
 process.exitCode = 1;
}
`;

function podFlags(name: string, volumes: string[]): string[] {
	const flags = [
		"--name",
		name,
		...templateFlags(volumes, limits),
		"--cap-drop",
		"ALL",
		"--security-opt",
		"no-new-privileges",
		"--user",
		"1000:1000",
		"--group-add",
		"1000",
		"--pids-limit",
		"256",
		"-w",
		"/workspace",
	];
	if (fixtureNetwork === undefined) {
		flags.push("--add-host", "host.docker.internal:host-gateway");
	} else {
		flags.push("--network", fixtureNetwork);
	}
	return flags;
}

async function container(
	label: string,
	name: string,
	args: string[],
): Promise<{ exit: number; ms: number }> {
	const started = Date.now();
	// Created first, so the sampler knows the container before its first process runs.
	const created = await output("docker", ["create", ...args]);
	const id = created.trim();
	containers.add(id);
	await watch(label, id);
	await sleep(SAMPLE_MS);
	await run("docker", ["start", id], { stdout: "ignore" });
	const waited = await output("docker", ["wait", id]);
	const exit = Number(waited.trim());
	const ms = Date.now() - started;
	await sleep(SAMPLE_MS * 2);
	// The sandbox writes to stderr, which `docker logs` passes through as its own stderr.
	await writeFile(
		path.join(work, `${name}.log`),
		await output("sh", ["-c", `docker logs ${id} 2>&1 | tail -n 400`]).catch(() => ""),
	);
	await run("docker", ["rm", "-f", id], { stdout: "ignore" });
	containers.delete(id);
	return { exit, ms };
}

async function review(index: number): Promise<ReviewRun> {
	const sessionId = randomUUID();
	sessions.set(sessionId, new Set());
	const volumes = DISK_VOLUMES.map((_, v) => `${runId}-${index}-v${v}`);
	for (const volume of volumes) {
		await run("docker", ["volume", "create", volume], { stdout: "ignore" });
		volumesCreated.add(volume);
	}
	// As the kubelet leaves an emptyDir when the Pod sets no fsGroup: root's and writable by every user.
	await run("docker", [
		"run",
		"--rm",
		"--user",
		"0",
		...volumes.flatMap((v, i) => ["-v", `${v}:/v${i}`]),
		"--entrypoint",
		"sh",
		image,
		"-c",
		volumes.map((_, i) => `chown 0:0 /v${i} && chmod 0777 /v${i}`).join(" && "),
	]);
	const startMs = Date.now();
	const runtime = await container(`review-${index}/runtime`, `${runId}-${index}-runtime`, [
		...podFlags(`${runId}-${index}-runtime`, volumes),
		...(options["node-options"] === "" ? [] : ["--env", `NODE_OPTIONS=${options["node-options"]}`]),
		"--entrypoint",
		RLIMITS[0] ?? "",
		image,
		...RLIMITS.slice(1),
		"node",
		"--disable-sigusr1",
		"--no-global-search-paths",
		"--input-type=module",
		"--eval",
		measure,
		gatewayUrl(),
		sessionId,
		String(workSeconds),
	]);
	const disk: Record<string, number> = {};
	const du = await output("docker", [
		"run",
		"--rm",
		"--user",
		"0",
		...volumes.flatMap((v, i) => ["-v", `${v}:/v${i}:ro`]),
		"--entrypoint",
		"du",
		image,
		"-sb",
		...volumes.map((_, i) => `/v${i}`),
	]);
	for (const line of du.trim().split("\n")) {
		const [bytes, mount] = line.split("\t");
		disk[DISK_VOLUMES[Number(mount?.slice(2))] ?? String(mount)] = Number(bytes);
	}
	for (const volume of volumes) {
		await run("docker", ["volume", "rm", "-f", volume], { stdout: "ignore" });
		volumesCreated.delete(volume);
	}
	sessions.delete(sessionId);
	return {
		index,
		runtimeExit: runtime.exit,
		runtimeMs: runtime.ms,
		startMs,
		diskBytes: disk,
		finished: finished.has(sessionId),
		log: `${runId}-${index}-runtime.log`,
	};
}

// ---------------------------------------------------------------- run and report

const MiB = (bytes: number) => Math.round((bytes / 1_048_576) * 10) / 10;
function summarize(label: string) {
	const mine = samples.filter((s) => s.label === label);
	const [first] = mine;
	const last = mine.at(-1);
	if (first === undefined || last === undefined) {
		return null;
	}
	const pick = (f: (s: Sample) => number) => mine.map(f);
	const stats = (values: number[]) => ({
		p50: MiB(percentile(values, 0.5) ?? 0),
		p95: MiB(percentile(values, 0.95) ?? 0),
		max: MiB(Math.max(...values)),
	});
	// Anonymous memory per command, summed over its processes at each tick: RSS would count the shared
	// pages of the Node binary once per process, the cgroup counts them once.
	const byProcess = new Map<string, { anon: number; rss: number; count: number }>();
	for (const s of mine) {
		const sum = new Map<string, { anon: number; rss: number; count: number }>();
		for (const p of s.procs) {
			const entry = sum.get(p.cmd) ?? { anon: 0, rss: 0, count: 0 };
			sum.set(p.cmd, {
				anon: entry.anon + p.anon,
				rss: Math.max(entry.rss, p.rss),
				count: entry.count + 1,
			});
		}
		for (const [cmd, value] of sum) {
			const peak = byProcess.get(cmd) ?? { anon: 0, rss: 0, count: 0 };
			byProcess.set(cmd, {
				anon: Math.max(peak.anon, value.anon),
				rss: Math.max(peak.rss, value.rss),
				count: Math.max(peak.count, value.count),
			});
		}
	}
	return {
		samples: mine.length,
		seconds: Math.round((last.t - first.t) / 100) / 10,
		memoryPeak: MiB(Math.max(...pick((s) => s.peak))),
		current: stats(pick((s) => s.current)),
		anon: stats(pick((s) => s.anon)),
		file: stats(pick((s) => s.file)),
		fileCache: stats(pick((s) => s.file - s.shmem)),
		shmem: stats(pick((s) => s.shmem)),
		kernel: stats(pick((s) => s.kernel)),
		pidsMax: Math.max(...pick((s) => s.pids)),
		cpuSeconds: Math.round(last.cpuUsec / 1e4) / 100,
		throttledSeconds: Math.round(last.throttledUsec / 1e4) / 100,
		processes: Object.fromEntries(
			largest(
				[...byProcess].filter(([, v]) => v.anon > 1_048_576),
				([, v]) => v.anon,
				REPORT_MAP_LIMIT,
			).map(([cmd, v]) => [
				cmd,
				{ anonMiB: MiB(v.anon), largestRssMiB: MiB(v.rss), atOnce: v.count },
			]),
		),
	};
}

function sampleCount(label: string): number {
	return samples.filter((s) => s.label === label).length;
}

let sampler: ChildProcess | undefined;
let samplerClosed: Promise<void> = Promise.resolve();
async function stopSampler() {
	sampler?.kill("SIGTERM");
	await succeeds("docker", ["rm", "-f", `${runId}-sampler`]);
	// A sampler that never started may never close its output.
	await Promise.race([samplerClosed, sleep(5000)]);
}

/** Removes what the run left in Docker: a review that failed midway leaves containers and volumes. */
async function cleanUp() {
	await stopSampler();
	await succeeds("docker", ["rm", "-f", `${runId}-gateway`]);
	for (const id of containers) {
		await succeeds("docker", ["rm", "-f", id]);
	}
	for (const volume of volumesCreated) {
		await succeeds("docker", ["volume", "rm", "-f", volume]);
	}
	if (fixtureNetwork !== undefined) {
		await succeeds("docker", ["network", "rm", fixtureNetwork]);
	}
	server.close();
	await rm(archive, { force: true });
	await rm(benchDir, { recursive: true, force: true });
}

const outFile =
	options.out === undefined ? path.join(work, "footprint.json") : path.resolve(options.out);
const load = loadavg();
const startedAt = new Date().toISOString();
const runs: ReviewRun[] = [];
// What a failed run still reports; a run that ends replaces it with the full report.
let report: Record<string, unknown> = { label: options.label, startedAt, options };
try {
	await mkdir(benchDir);
	await writeFile(idsFile, "");
	const archiveBytes = await packWorkspace();
	await startGateway();
	sampler = startSampler();
	await sleep(1500);
	const settled = await Promise.allSettled(
		Array.from({ length: reviews }, async (_, index) => review(index)),
	);
	for (const [index, result] of settled.entries()) {
		if (result.status === "fulfilled") {
			runs.push(result.value);
		} else {
			failures.push(`review ${String(index)}: ${errorMessage(result.reason)}`);
		}
	}
	await stopSampler();

	// These are only the benchmark containers. Host services and other Pods require the cluster sampler.
	const ticks = new Map<number, number>();
	for (const s of samples) {
		const bucket = s.t;
		ticks.set(bucket, (ticks.get(bucket) ?? 0) + s.current);
	}
	report = {
		label: options.label,
		startedAt,
		host: {
			loadavg: load.map((l) => Math.round(l * 10) / 10),
			cpus: cpus().length,
			platform: process.platform,
		},
		image,
		volumes: { disk: DISK_VOLUMES },
		stage,
		practices,
		workspaceArchiveMiB: MiB(archiveBytes),
		limits: { ...limits, nodeOptions: options["node-options"] },
		model: { toolCallsPerSession: toolCalls, latencyMs, ...modelStats },
		reviews: runs.map((r) => ({
			...r,
			diskMiB: Object.fromEntries(Object.entries(r.diskBytes).map(([k, v]) => [k, MiB(v)])),
			runtime: summarize(`review-${r.index}/runtime`),
		})),
		concurrentPeakMiB: MiB(Math.max(0, ...ticks.values())),
	};
} catch (error) {
	failures.push(`the run stopped: ${errorMessage(error)}`);
} finally {
	await cleanUp();
	const decided = verdict({
		reviews: runs.map((r) => ({
			...r,
			runtimeSamples: sampleCount(`review-${r.index}/runtime`),
		})),
		practices,
		submits: modelStats.submits,
		malformed,
		errors: failures,
	});
	await writeFile(
		path.join(work, "samples.jsonl"),
		samples.map((sample) => JSON.stringify(sample)).join("\n"),
	);
	const text = JSON.stringify({ ...report, verdict: decided, budgets: BUDGETS }, null, 2);
	await writeFile(outFile, `${text}\n`);
	process.stdout.write(`${text}\n`);
	for (const reason of decided.reasons) {
		process.stderr.write(`sandbox footprint: ${reason}\n`);
	}
	process.exitCode = decided.passed ? 0 : 1;
}
process.exit();
