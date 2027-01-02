// An invented workspace for the session tests: Java with the database of working together
// in memory, a model that follows a script, and workerd on a disk that survives a kill.

import assert from "node:assert/strict";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { once } from "node:events";
import {
	globSync,
	mkdtempDisposableSync,
	readFileSync,
	statSync,
	unlinkSync,
	writeFileSync,
} from "node:fs";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";
import { setTimeout as delay } from "node:timers/promises";
import { z } from "zod";
import type { Address } from "#src/mentoring/sessions/together/forms.ts";
import type {
	DueFeedback,
	RecurringFeedback,
	SubjectNow,
} from "#src/reviews/workflows/contract/session.ts";
import { Database, type Facts } from "./fake.ts";

import { answered, Workers } from "./workers.ts";

import { modelStream, type Call, type Words } from "./model-stream.ts";

export type { Call } from "./model-stream.ts";
// What the model sees in one request, as the script needs it.
export interface View {
	personal: boolean;
	// The input of the turn: what a person wrote, what arrived, what the turn already did.
	input: string;
	// What a person wrote, if this turn answers a person.
	asked?: string;
	// The rows that were read for this request only.
	now: string;
	// The answers of the tools that this turn called, in order.
	results: string[];
	raw: string;
}
const wireMessage = z.object({
	role: z.string(),
	content: z.union([z.string(), z.array(z.object({ text: z.string().optional() }))]).nullish(),
});
const textOf = ({ content }: z.infer<typeof wireMessage>) => {
	if (typeof content === "string") {
		return content;
	}
	return (content ?? []).map((part) => part.text ?? "").join("");
};
const envelope = z.object({
	op: z.string(),
	key: z.string(),
	body: z.looseObject({}),
});

const none = () => false;
const noScript = (): Call => ({ name: "end", arguments: { reason: "No script" } });
export const accepted = async (sent: Promise<{ ok: boolean }>) => {
	const answer = await sent;
	assert.ok(answer.ok, JSON.stringify(answer));
};
async function bodyOf(request: IncomingMessage) {
	let raw = "";
	request.setEncoding("utf8");
	for await (const chunk of request) {
		raw += String(chunk);
	}
	return raw;
}

// The calls that Java answers the same each time.
const always = new Map<string, object>([
	["find", { state: "candidates", items: [] }],
	["follow", { state: "candidates", items: [] }],
	["search", { state: "candidates", items: [] }],
	[
		"open",
		{
			state: "opened",
			item: "pr1",
			kind: "pull_request",
			common: "pull_request",
			partType: "comment",
			instructions: "Read the thread.",
			filterHelp: "",
			partTypes: { comment: "Threads." },
			relations: {},
			version: "A",
			evidence: "e1",
			content: [
				{
					partType: "comment",
					partKey: "11",
					version: "message-v2",
					format: "text",
					content: "Please add a test.",
					writer: {
						name: "Pat",
						time: "2026-01-01T00:00:00Z",
						serverId: "hidden-provider",
						subject: "hidden-subject",
						teamId: "hidden-team",
						accountId: "hidden-account",
					},
				},
			],
		},
	],
	[
		"history",
		{
			state: "events",
			item: "pr1",
			since: "2026-01-01T00:00:00Z",
			events: [
				{
					event: "opened",
					label: "Opened",
					recorded: "2026-01-01T00:00:01Z",
					changes: [],
				},
			],
			gap: "incomplete",
		},
	],
	["dispatch", { state: "send" }],
	["settle", { recorded: true }],
	["decided", { recorded: true }],
	[
		"offers",
		{
			offers: [
				{
					name: "comment",
					operation: "COMMENT",
					words: "Write one comment on the item.",
					inputs: [{ name: "place", words: "Where to comment", required: false }],
					own: [],
				},
				{
					name: "reply",
					operation: "REPLY",
					words: "Answer in a thread.",
					inputs: [
						{ name: "text", words: "Answer", required: true },
						{ name: "thread", words: "The thread", required: true },
						{ name: "message", words: "The message", required: true },
					],
					own: [],
				},
			],
		},
	],
]);
const operations = ["say"];
/** A build here would replace the files under the engines that `state.ts` runs at the same time. */
function refuseStaleBundle() {
	const built = statSync("dist/engine.capnp", { throwIfNoEntry: false })?.mtimeMs ?? 0;
	const newer = globSync(["src/**/*.ts", "*.capnp", "build.ts"]).find(
		(file) => statSync(file).mtimeMs > built,
	);
	assert.equal(newer, undefined, `dist/ is older than ${newer ?? ""}. Run node build.ts first.`);
}

export class World extends AsyncDisposableStack {
	readonly token = randomBytes(32).toString("hex");
	readonly db: Database;
	readonly workspace: string;
	// Every request to the model, with the session it came from.
	readonly prompts: { owner: string; raw: string }[] = [];
	// What the model was asked to sum up, when a conversation was too long for it.
	readonly summed: string[] = [];
	// Every call that a session made to Java, in order.
	readonly calls: { owner: string; op: string; key: string; turn?: unknown; cause?: unknown }[] =
		[];
	readonly looks = new Map<string, { item: string; question: string }>();
	readonly appears: string[] = [];
	// How each turn ended, as the operator learns it.
	readonly ends: string[] = [];
	// Why nothing was decided about news that no turn reads again by itself.
	readonly unfinished: string[] = [];
	// The goals that the personal sessions made, beside the one that the person has.
	// What Java says about the item that a question names. An item without an entry stands as it was.
	readonly subjects = new Map<string, SubjectNow>();
	// Feedback that is due for a person, and what their page shows. Java refuses a text with one of `barredWords`.
	due: DueFeedback[] = [];
	readonly page: (RecurringFeedback & { looked?: string[] | undefined })[] = [];
	barredWords?: string;
	readonly goals: {
		id: string;
		words?: string;
		competency?: string;
		startedBy: string;
		state: string;
	}[] = [];
	// Answers in a direct message of a tool, by key.
	readonly sent = new Map<string, string>();
	readonly deliveries = new Map<string, string>();
	readonly withdrawn = new Set<string>();
	// Comments that asked for a review and started none, on one item. `decided` holds each decision that Java kept.
	readonly requests: { id: string; offered: boolean; decided?: boolean }[] = [];
	otherNews = false;
	// Runs once while Java answers this operation.
	readonly during = new Map<string, () => Promise<void>>();
	// Runs after Java reads the inbox, before the session receives the result.
	afterInbox?: () => Promise<void>;
	// Wakes for sessions that this package does not run.

	// Changed by a release: the model that Java binds.
	model = "one";
	imageTokens?: number;
	image?: object;
	readonly reservations: number[] = [];
	// The operations that Java does not have, and those that it refuses.
	readonly missing = new Set<string>();
	readonly refuses = new Set<string>();
	// An admin stopped the instance: Java refuses each model call at this step.
	paused?: "reserve" | "dispatch";
	unbound?: "model" | "reserve";
	// The size of its context, in tokens.
	context = 200_000;
	// Wakes that are held back, to choose the order of a scenario.
	hold: (session: Address) => boolean = none;
	// The model answers after this. A script that returns "stop" stops the process instead, and "fail" is
	// an error of the provider.
	thinks: Promise<unknown> = Promise.resolve();
	// How many requests reached the model.
	asked = 0;
	script: (view: View, owner: string) => Call | Words | "stop" | "fail" = noScript;
	private readonly dies = new Map<string, (() => void) | undefined>();
	private waking: { session: Address; key: string }[] = [];
	private readonly workers = this.use(new Workers());
	private readonly disk = this.use(mkdtempDisposableSync(path.join(tmpdir(), "session-test-")));
	private host?: Awaited<ReturnType<Workers["serve"]>>;
	private down: Promise<unknown> = Promise.resolve();
	private config = "";
	private javaPort = 0;
	private wakes = 0;
	private readonly lost = new Set<string>();
	private last = "";

	constructor(facts: Facts, db = new Database(facts)) {
		super();
		this.db = db;
		this.workspace = facts.workspace;
	}
	// The process stops when Java gets this call: before Java does it, or after it and before
	// the answer. `then` runs while the process is down.
	dieOn(op: string, when: "before" | "after", then?: () => void) {
		this.dies.set(`${op}:${when}`, then);
	}
	// Java does the next call of this kind, and its answer is lost. The process stays.
	lose(op: string) {
		this.lost.add(op);
	}
	get pendingDeaths() {
		return [...this.dies.keys()];
	}
	private die(label: string) {
		if (!this.dies.has(label)) {
			return false;
		}
		const then = this.dies.get(label);
		this.dies.delete(label);
		this.stop(then);
		return true;
	}
	// The request stays without an answer until the process is gone. A process that sees its connection end before the
	// stop tells the model about an error, and that is another case (`lose`).
	private stop(then?: () => void) {
		const before = this.down;
		const again = async () => {
			// Two stops can come close together. Two processes on one disk lock each other out.
			await before;
			await this.kill();
			then?.();
			await this.start();
		};
		this.down = again();
	}
	private ended(owner: string, body: unknown) {
		const { end, unfinished } = z
			.object({
				turn: z.uuid(),
				end: z.enum(["decided", "limited", "failed", "stopped"]),
				unfinished: z.object({ reason: z.string(), items: z.array(z.string()) }).optional(),
			})
			.parse(body);
		this.ends.push(`${owner}|${end}`);
		if (unfinished) {
			this.unfinished.push(`${unfinished.items.join(",")}: ${unfinished.reason}`);
		}
	}
	private other(op: string, owner: string, body: Record<string, unknown>) {
		const same = always.get(op);
		if (op === "open" && this.image) {
			// Only one part has a picture: the answer names it.
			return { ...same, partType: "attachment", partKey: "shot", image: this.image };
		}
		if (same) {
			return same;
		}
		if (op === "asked") {
			const { news } = this.db.call("inbox", {
				session: `shared:${owner.slice("session:shared:".length)}`,
			});
			const waits = this.requests.length === 0 || this.otherNews || news.length > 0;
			return {
				requests: this.requests
					.filter((one) => one.decided === undefined)
					.map(({ id, offered }) => ({ id, offered })),
				...(waits ? {} : { read: 1 }),
			};
		}
		assert.equal(op, "answer", `No fake for ${op}`);
		const { id, say } = z.object({ id: z.string(), say: z.boolean() }).parse(body);
		const one = this.requests.find((request) => request.id === id);
		assert.ok(one);
		one.decided ??= say;
		return { recorded: true };
	}
	private profile(owner: string, key: string, body: Record<string, unknown>) {
		const preference = z
			.object({
				change: z.object({
					op: z.literal("preference"),
					preference: z.object({ words: z.string() }),
				}),
			})
			.safeParse(body).data?.change.preference.words;
		if (preference !== undefined) {
			this.db.preferences.set(owner.slice(owner.indexOf("/") + 1), preference);
		}
		const asked = z
			.object({
				change: z.object({
					goal: z.object({
						id: z.string().optional(),
						words: z.string().optional(),
						state: z.string(),
					}),
				}),
			})
			.safeParse(body).data?.change.goal;
		if (asked) {
			const id = asked.id ?? `made-${key}`;
			const goal = this.goals.find((one) => one.id === id);
			if (goal) {
				Object.assign(goal, asked);
			} else if (asked.id === undefined && asked.words !== undefined) {
				this.goals.push({
					id,
					words: asked.words,
					startedBy: "hephaestus",
					state: asked.state,
				});
			}
		}
		return {
			goals: [
				{
					id: "g1",
					words: `Goal of ${owner}: handle errors on purpose`,
					startedBy: "person",
					state: "active",
				},
				...this.goals.filter((one) => one.state !== "ended"),
			],
			preferences: [{ on: "always", words: "Ask one question before you explain" }],
			note: { text: "I lead the payments work.", revision: 1 },
			app: "https://hephaestus.test/w/acme/conversation",
		};
	}
	private recurring(body: unknown) {
		const { feedback, looked } = z
			.object({
				looked: z.array(z.string()).optional(),
				feedback: z
					.strictObject({
						id: z.uuid(),
						headline: z.string(),
						text: z.string(),
						nextStep: z.string(),
					})
					.optional(),
			})
			.parse(body);
		if (!feedback) {
			return this.due[0] ? { due: this.due[0] } : {};
		}
		if (this.page.some((one) => one.id === feedback.id)) {
			return { saved: true };
		}
		if (this.barredWords !== undefined && feedback.text.includes(this.barredWords)) {
			return {
				saved: false,
				refused: "Rewrite text without the link that the evidence does not supply.",
			};
		}
		if (!this.due.some((one) => one.id === feedback.id)) {
			return { saved: false, refused: "This feedback is no longer due. Do not write it again." };
		}
		this.due = this.due.filter((one) => one.id !== feedback.id);
		this.page.push({ ...feedback, looked });
		return { saved: true };
	}
	private java(owner: string, op: string, key: string, body: Record<string, unknown>): unknown {
		switch (op) {
			case "together": {
				const request = z.object({ op: z.string(), request: z.looseObject({}) }).parse(body);
				// The fake checks nothing of the wire. The session's own types did.
				// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- the operation and its request arrive as data
				return this.db.call(request.op as "inbox", request.request as never);
			}
			case "model": {
				return {
					id: "instance:17",
					digest: createHash("sha256").update(this.model).digest("hex"),
					context: this.context,
					maxOutput: 16_384,
					operations: operations.filter((one) => !this.missing.has(one)),
				};
			}
			case "profile": {
				return this.profile(owner, key, body);
			}
			case "checks": {
				return checks(body);
			}
			case "recurring": {
				return this.recurring(body);
			}
			case "about": {
				const { subject } = z.object({ subject: z.object({ item: z.string() }) }).parse(body);
				return this.subjects.get(subject.item) ?? { state: "open" };
			}
			case "practices": {
				return {
					workspace: "Payments",
					practices: [
						{
							id: "p1",
							title: "Errors are handled on purpose",
							summary: "Each error has an owner",
						},
					],
				};
			}
			case "reply": {
				const { message, text } = z
					.strictObject({
						owner: z.object({ kind: z.literal("session"), address: z.string() }),
						key: z.string(),
						message: z.uuid(),
						to: z.strictObject({ kind: z.literal("tool"), place: z.uuid() }),
						text: z.string().optional(),
					})
					.parse(body);
				if (text === undefined) {
					this.deliveries.delete(message);
					this.withdrawn.add(message);
				} else {
					this.sent.set(key, text);
					this.deliveries.set(message, text);
				}
				return { state: "pending", reason: "Waiting for the tool" };
			}
			case "opens": {
				const { of } = z.object({ of: z.array(z.unknown()) }).parse(body);
				return { open: of.map(() => false) };
			}
			case "appears": {
				const { subjects } = z.object({ subjects: z.array(z.string()) }).parse(body);
				this.appears.push(...subjects.map((subject) => `${owner}|${subject}`));
				return { recorded: true };
			}
			case "ended": {
				this.ended(owner, body);
				return { recorded: true };
			}
			case "review": {
				const asked = z.object({ item: z.string(), question: z.string() }).parse(body);
				this.looks.set(key, asked);
				return { review: `look-${String([...this.looks.keys()].indexOf(key) + 1)}` };
			}
			case "reserve": {
				this.reservations.push(z.number().parse(body.maxInput));
				return {
					state: "granted",
					lease: "a",
					expires: "2030-01-01T00:00:00Z",
					binding: { id: "instance:17", digest: createHash("sha256").update("test").digest("hex") },
					maxOutput: 16_384,
				};
			}
			default: {
				return this.other(op, owner, body);
			}
		}
	}
	private complete(raw: string): Call | Words | "stop" | "fail" {
		const { messages } = z.object({ messages: z.array(wireMessage) }).parse(JSON.parse(raw));
		const texts = messages.map((message) => ({ role: message.role, text: textOf(message) }));
		if (texts[0]?.text.startsWith("You are a context summarization assistant") === true) {
			this.summed.push(texts.at(-1)?.text ?? "");
			return { words: `Summary ${String(this.summed.length)}` };
		}
		const last = texts.findLastIndex(
			({ role, text }) => role === "user" && text.startsWith("Input of this turn."),
		);
		const now = texts.at(-1);
		const input = texts[last];
		assert.ok(
			input && now?.role === "user" && now.text.startsWith("Now."),
			"the rows of now are last",
		);
		assert.equal(
			texts.filter(({ role, text }) => role === "user" && text.startsWith("Now.")).length,
			1,
			"a request holds one copy of the rows of now",
		);

		const view: View = {
			personal: raw.includes("This conversation is private: only this person reads it."),
			input: input.text,
			asked: /^The person wrote:\n(?<text>[^\n]*)/mu.exec(input.text)?.groups?.text,
			now: now.text,
			results: texts
				.slice(last + 1, -1)
				.flatMap(({ role, text }) => (role === "tool" ? [text] : [])),
			raw,
		};
		// The rows of now name the session: a personal session's profile and a shared session's item.
		let owner = `session:shared:${String(/On item:(?<id>[^\s:]+)/u.exec(now.text)?.groups?.id)}`;
		if (view.personal) {
			owner = String(/session:personal:\d+\/\d+/u.exec(raw)?.[0]);
		}
		this.prompts.push({ owner, raw });
		return this.script(view, owner);
	}
	private async serve(request: IncomingMessage, response: ServerResponse) {
		try {
			await this.answer(request, response);
		} catch (error) {
			console.error(error);
			response.statusCode = 500;
			response.end();
		}
	}
	private refusal(name: string) {
		if (this.refuses.has(name)) {
			return "invalid";
		}
		if (this.unbound === name) {
			return "unbound";
		}
		if (this.paused === name) {
			return "paused";
		}
	}
	private async answer(request: IncomingMessage, response: ServerResponse) {
		const raw = await bodyOf(request);
		const op = request.url?.split("/").at(-1) ?? "";
		if (op === "completions") {
			this.asked += 1;
			await this.thinks;
			if (this.die("provider:before")) {
				return;
			}
			const call = this.complete(raw);
			if (call === "stop") {
				this.stop();
				return;
			}
			if (call === "fail") {
				response.statusCode = 500;
				response.end("{}");
				return;
			}
			response.setHeader("Content-Type", "text/event-stream");
			response.end(modelStream(raw, call));
			return;
		}
		const owner = String(request.headers["x-runtime-owner"]);
		const wire = envelope.parse(JSON.parse(raw));
		const name = op === "together" ? z.object({ op: z.string() }).parse(wire.body).op : op;
		this.calls.push({
			owner,
			op: name,
			key: wire.key,
			cause: wire.body.cause,
			...(wire.body.turn === undefined ? {} : { turn: wire.body.turn }),
		});
		if (this.die(`${name}:before`)) {
			return;
		}
		const meanwhile = this.during.get(name);
		this.during.delete(name);
		await meanwhile?.();
		const reason = this.refusal(name);
		if (reason) {
			response.end(JSON.stringify({ ok: false, reason }));
			return;
		}
		let value: unknown;
		try {
			value = this.java(owner, op, wire.key, wire.body);
		} catch (error) {
			if (!(error instanceof Error && error.message.startsWith("Unknown item"))) {
				throw error;
			}
			response.end(JSON.stringify({ ok: false, reason: "invalid" }));
			return;
		}
		if (name === "inbox" && this.afterInbox) {
			const after = this.afterInbox;
			delete this.afterInbox;
			await after();
		}
		if (this.die(`${name}:after`)) {
			return;
		}
		if (this.lost.delete(name)) {
			response.destroy();
			return;
		}
		response.end(JSON.stringify({ ok: true, value }));
	}
	async open() {
		refuseStaleBundle();
		const server = createServer((request, response) => {
			void this.serve(request, response);
		});
		server.listen(0, "127.0.0.1");
		await once(server, "listening");
		this.defer(() => {
			server.closeAllConnections();
			server.close();
		});
		const address = server.address();
		assert.ok(address !== null && typeof address === "object");
		this.javaPort = address.port;
		this.config = `session-${randomUUID()}`;
		const file = `dist/${this.config}.capnp`;
		writeFileSync(
			file,
			readFileSync("dist/engine.capnp", "utf8").replace(
				/\(name="provider",network=.*\),/u,
				`(name="provider",external=(address="127.0.0.1:${String(address.port)}",http=())),`,
			),
		);
		this.defer(() => unlinkSync(file));
		await this.start();
	}
	private async start() {
		this.host = await this.workers.serve(
			this.config,
			[
				`--external-addr=java=127.0.0.1:${String(this.javaPort)}`,
				`--directory-path=do-storage=${this.disk.path}`,
			],
			{
				HEPHAESTUS_RUNTIME_TOKEN: this.token,
				MODEL_BINDINGS: JSON.stringify({
					"instance:17": {
						model: "test",
						imageTokens: this.imageTokens,
						url: "https://provider/v1/chat/completions",
					},
				}),
			},
		);
	}
	private async kill() {
		const worker = this.host?.worker;
		if (!worker || worker.exitCode !== null || worker.signalCode !== null) {
			return;
		}
		const exit = once(worker, "exit");
		worker.kill("SIGKILL");
		await exit;
	}
	/** Asks the process to stop, as Kubernetes does. Returns how many milliseconds it took. */
	async leave() {
		await this.down;
		const worker = this.host?.worker;
		assert.ok(worker);
		const exit = once(worker, "exit");
		const started = performance.now();
		worker.kill("SIGTERM");
		await exit;
		return performance.now() - started;
	}
	// The process stops without a warning and starts again on the same disk.
	async restart(then?: () => void) {
		await this.down;
		this.stop(then);
		await this.down;
	}
	// Java repeats a request with the same key until it has an answer.
	async post(
		address: Address,
		op: string,
		key: string,
		body: object,
		person?: string,
		headers: Record<string, string> = {},
	) {
		for (let attempt = 0; ; attempt += 1) {
			await this.down;
			try {
				return await this.once(address, op, key, body, person, headers);
			} catch (error) {
				if (attempt === 40) {
					throw error;
				}
				await delay(50);
			}
		}
	}
	private async once(
		address: Address,
		op: string,
		key: string,
		body: object,
		person: string | undefined,
		headers: Record<string, string>,
	) {
		const response = await answered(async () =>
			fetch(`http://127.0.0.1:${String(this.host?.port)}/internal/runtime/${op}`, {
				method: "POST",
				headers: {
					authorization: `Bearer ${this.token}`,
					"x-runtime-workspace": this.workspace,
					"x-runtime-principal": person === undefined ? "system" : `account:${person}`,
					"x-runtime-generation": "1",
					"x-runtime-owner": `session:${address}`,
					"x-runtime-audience": address.startsWith("personal:") ? "PERSONAL" : "OPERATIONAL",
					...headers,
				},
				body: JSON.stringify({ workspace: this.workspace, key, body, op }),
			}),
		);
		assert.equal(response.status, 200);
		return z
			.union([
				z.object({ ok: z.literal(true), value: z.looseObject({}) }),
				z.object({ ok: z.literal(false), reason: z.string() }),
			])
			.parse(await response.json());
	}
	/** Guards `forgets`: it proves nothing about a text that the store never held. */
	async holds(texts: string[]) {
		assert.deepEqual(this.written(texts), texts);
		await this.workers.holds(texts);
	}
	/** Nothing of these texts is left: no file, also not in its free pages, and no object of the bucket. */
	async forgets(texts: string[]) {
		assert.deepEqual(this.written(texts), []);
		await this.workers.forgets(texts);
	}
	private written(texts: string[]) {
		// In a cluster, a directory can have such a name too.
		const files = globSync("**/*.sqlite*", { cwd: this.disk.path, withFileTypes: true })
			.filter((entry) => entry.isFile())
			.map((entry) => readFileSync(path.join(entry.parentPath, entry.name)));
		return texts.filter((text) => files.some((file) => file.includes(text)));
	}
	// Every stored row of every session as text: its key-value rows and its transcripts.
	stored() {
		let all = "";
		for (const file of globSync("**/*.sqlite", { cwd: this.disk.path })) {
			if (file.endsWith("metadata.sqlite")) {
				continue;
			}
			using db = new DatabaseSync(path.join(this.disk.path, file), {
				readOnly: true,
				readBigInts: true,
			});
			for (const { name } of db
				.prepare("SELECT name FROM sqlite_master WHERE type='table'")
				.all()) {
				for (const row of db.prepare(`SELECT * FROM "${String(name)}"`).all()) {
					for (const value of Object.values(row)) {
						all +=
							value instanceof Uint8Array ? new TextDecoder("latin1").decode(value) : String(value);
					}
				}
			}
		}
		return all;
	}
	personal(person: string): Address {
		return `personal:${this.workspace}/${person}`;
	}
	// A person writes to Hephaestus in the app.
	async say(
		person: string,
		text: string,
		key: string = randomUUID(),
		at = new Date().toISOString(),
	) {
		return this.post(
			this.personal(person),
			"event",
			key,
			{
				to: this.personal(person),
				at,
				cause: { source: "person", id: person, at, root: key },
				body: {
					kind: "said",
					message: {
						conversation: "main",
						surface: { kind: "app" },
						sender: person,
						nativeId: key,
						revision: "1",
						at,
						text,
						attachments: [],
					},
				},
			},
			person,
		);
	}
	async inspect(address: Address, query: object, person?: string) {
		const answer = await this.post(
			address,
			"inspect",
			"inspect",
			{ owner: { kind: "session", address }, query },
			person,
		);
		assert.ok(answer.ok, JSON.stringify(answer));
		return z.object({ page: z.object({ value: z.unknown() }) }).parse(answer.value).page.value;
	}
	async answers(person: string) {
		const page = z
			.object({ content: z.array(z.object({ sender: z.string(), text: z.string() })) })
			.parse(
				await this.inspect(
					this.personal(person),
					{ op: "entries", conversation: "main", size: 100 },
					person,
				),
			);
		return page.content
			.filter((message) => message.sender === "hephaestus")
			.map((message) => message.text)
			.toReversed();
	}
	// Java wakes a session until the session has taken the wake. A wake has one key.
	private async pump() {
		for (const wake of this.db.takeWakes()) {
			if (!this.waking.some((one) => one.session === wake.session)) {
				this.wakes += 1;
				this.waking.push({ session: wake.session, key: `wake-${String(this.wakes)}` });
			}
		}
		const taken = new Set<string>();
		for (const wake of this.waking) {
			if (this.hold(wake.session)) {
				continue;
			}
			const at = new Date().toISOString();
			const sent = await this.post(wake.session, "event", wake.key, {
				to: wake.session,
				at,
				cause: { source: "event", id: wake.key, root: wake.key, at },
				body: { kind: "wake", cause: wake.key, effect: "WAKE" },
			}).catch(() => undefined);
			if (sent?.ok === true) {
				taken.add(wake.key);
			}
		}
		this.waking = this.waking.filter((wake) => !taken.has(wake.key));
	}
	// Something arrived for the session, as Java says it.
	wake(session: Address) {
		this.waking.push({ session, key: randomUUID() });
	}
	// The session has no open turn, owes Java nothing and has read every wake that is not held.
	async idle(address: Address) {
		const status = await this.post(address, "control", "status", {
			owner: { kind: "session", address },
			generation: 1,
			op: "status",
		}).catch(() => undefined);
		this.last = `${address}: ${JSON.stringify(status)}`;
		return (
			status?.ok === true &&
			status.value.state === "waiting" &&
			!this.waking.some((wake) => wake.session === address && !this.hold(address))
		);
	}
	// Waits until the condition holds. Wakes go out meanwhile, as Java sends them.
	async until(label: string, done: () => boolean | Promise<boolean>, seconds = 30) {
		for (let i = 0; i < seconds * 20; i += 1) {
			await this.down;
			await this.pump();
			// A session can wake another one while `done` asks them in turn.
			if (
				this.waking.every((wake) => this.hold(wake.session)) &&
				(await done()) &&
				!this.db.wakesWait
			) {
				return;
			}
			await delay(50);
		}
		assert.fail(`Not reached: ${label}. ${this.last} waking ${JSON.stringify(this.waking)}`);
	}
	async settled(label: string, ...sessions: Address[]) {
		await this.until(label, async () => {
			for (const session of sessions) {
				if (!(await this.idle(session))) {
					return false;
				}
			}
			return this.pendingDeaths.length === 0;
		});
	}
}

function checks(body: unknown) {
	const { request } = z
		.object({ request: z.object({ op: z.string(), id: z.string().optional() }) })
		.parse(body);
	if (request.op === "list") {
		return {
			found: true,
			text: '- r1: "Errors are handled" NOT_MET: The retry hides the error.',
			items: ["pr1"],
		};
	}
	return request.id === "r1"
		? { found: true, text: "Observation r1. Evidence: catch {} in retry.ts" }
		: { found: false, text: "No check has this id." };
}
