import { z } from "zod";
import { questionRequests } from "#src/mentoring/sessions/session/question.ts";
import { Session } from "#src/mentoring/sessions/session/session.ts";
import { envelope } from "#src/mentoring/sessions/session/wire.ts";
import { sha, type Env as Runtime } from "#src/platform/runtime/transport.ts";
import { questionEnd } from "#src/reviews/workflows/contract/question.ts";
import { modelStream } from "./model-stream.ts";
import type { png } from "./png.ts";
import { granted, permission } from "./provider.ts";
import type { Receiver } from "./receiver.ts";

interface Env extends Runtime {
	IMAGE: typeof png;
	ROOM: DurableObjectNamespace<Room>;
	RECEIVER: DurableObjectNamespace<Receiver>;
}
async function record(env: Env, kind: string, key: string, details: unknown) {
	if (await env.RECEIVER.getByName("test").record(kind, key, JSON.stringify(details))) {
		await scheduler.wait(30_000);
	}
}
const at = { workspace: "17", address: "shared:42" } as const;
export class Room extends Session {
	protected override readonly patience = 8000;
	protected override readonly wordsLimit = 10_000;
	async nextAlarm() {
		return this.ctx.storage.getAlarm();
	}
	// Every row of every transcript.
	async remembers(words: string) {
		await this.control(at, "status");
		const { sql } = this.ctx.storage;
		const tables = sql
			.exec<{ name: string }>(
				"SELECT name FROM sqlite_master WHERE name GLOB 'pi_*' AND type='table'",
			)
			.toArray();
		const text = tables
			.flatMap(({ name }) => sql.exec(`SELECT * FROM "${name}"`).toArray())
			.flatMap((row) => Object.values(row))
			.map((value) =>
				value instanceof ArrayBuffer ? new TextDecoder().decode(value) : String(value),
			)
			.join("\n");
		if (text.includes("One sentence, please.")) {
			throw new Error("The conversation keeps how a person wants feedback");
		}
		return text.includes(words);
	}
	async admit(content: string) {
		const parsed = envelope.safeParse(JSON.parse(content));
		if (!parsed.success) {
			return "invalid";
		}
		const { to } = parsed.data;
		const result = await this.accept({ ...at, address: to }, parsed.data.cause.id, parsed.data);
		return "value" in result ? result.value.position : result.reason;
	}
	// Two messages arrive at a session that is not open yet, the second `gap` steps after the first.
	async beside(gap: number, first: string, second?: string) {
		const one = this.admit(first);
		for (let step = 0; step < gap; step += 1) {
			await Promise.resolve();
		}
		return Promise.all(second === undefined ? [one] : [one, this.admit(second)]);
	}
}
const call = z.object({
	op: z.enum([
		"reserve",
		"dispatch",
		"settle",
		"open",
		"offers",
		"receipt",
		"together",
		"decided",
		"news",
		"told",
		"learning",
	]),
	key: z.string(),
	body: z.object({
		owner: z.strictObject({
			kind: z.literal("session"),
			address: z.enum(["shared:42", "shared:17/3/T1/C1"]),
		}),
		item: z.literal("42").optional(),
		thread: z.string().optional(),
		message: z.string().optional(),
		since: z.string().optional(),
		key: z.string().optional(),
		id: z.string().optional(),
		request: z.unknown().optional(),
		cause: z.unknown().optional(),
		turn: z.uuid().optional(),
		outcome: z.string().optional(),
		reason: z.string().optional(),
		input: z.unknown().optional(),
		op: z.enum(["say", "look"]).optional(),
		told: z
			.array(z.strictObject({ item: z.string(), id: z.string(), words: z.string() }))
			.optional(),
	}),
});
// A test edits a message by its id. Nobody tells the session.
async function wordsOf(env: Env, id: string) {
	const { edited } = await env.RECEIVER.getByName("test").inspect();
	return String(edited?.filter(({ key }) => key === id).length ?? 0);
}
async function told(env: Env, ...ids: string[]) {
	return Promise.all(ids.map(async (id) => ({ item: "42", id, words: await wordsOf(env, id) })));
}
async function compared(
	env: Env,
	key: string,
	all: readonly { item: string; id: string; words: string }[],
) {
	const receiver = env.RECEIVER.getByName("test");
	await receiver.record("told", key, JSON.stringify(all));
	const { tool } = await receiver.inspect();
	const mode = tool?.at(-1)?.details;
	const items = [...new Set(all.map(({ item }) => item))];
	if (mode === "stored" || mode === "silent") {
		// Only the first one names a time.
		const until = mode === "stored" ? new Date(Date.now() + 3000).toISOString() : undefined;
		return ok({
			gone: [],
			compared: [],
			unread: [],
			away: items.map((item) => ({ item, until })),
		});
	}
	if (mode === "other") {
		// Only the tool of the question answers. The other one names a time that is far away.
		const until = new Date(Date.now() + 3_600_000).toISOString();
		return ok({
			gone: [],
			compared: items.filter((item) => item === "42"),
			unread: [],
			away: items.filter((item) => item !== "42").map((item) => ({ item, until })),
		});
	}
	// A slow tool has time for eight of them.
	const read = items.slice(0, 8);
	const now = await Promise.all(
		all
			.filter(({ item }) => read.includes(item))
			.map(async (one) => ({ one, words: await wordsOf(env, one.id) })),
	);
	return ok({
		gone: now.filter(({ one, words }) => one.words !== words).map(({ one }) => one),
		compared: read,
		unread: [],
		away: [],
	});
}
const ok = (value: object) => Response.json({ ok: true, value });
function checkFeedback(raw: string, content: string) {
	let thread = "9";
	if (content.includes("Which check passed?")) {
		thread = "10";
	} else if (content.includes("Did that check fail?")) {
		thread = "11";
	}
	if (
		!raw.includes(String.raw`Work version \"head\"`) ||
		!raw.includes(`Earlier on thread ${thread}.`) ||
		raw.match(/Earlier on thread/gu)?.length !== 1 ||
		raw.includes("internal-key") ||
		raw.match(/The check needs steps/gu)?.length !== 1 ||
		raw.includes("hidden-finding") ||
		raw.split("One sentence, please.").length !== 2
	) {
		throw new Error("Missing or unrelated feedback in the question");
	}
}
function requestOf(raw: string) {
	const { messages, tools } = z
		.object({
			messages: z.array(z.object({ role: z.string(), content: z.unknown() })),
			tools: z.array(z.object({ function: z.object({ name: z.string() }) })),
		})
		.parse(JSON.parse(raw));
	const names = tools
		.map((tool) => tool.function.name)
		.toSorted()
		.join(",");
	const question = messages.findLastIndex(
		(m) => m.role === "user" && JSON.stringify(m).includes("Work version"),
	);
	// The provider drops the first empty answer. Count that request and the current one.
	const last =
		JSON.stringify(messages.at(question) ?? "").includes("Try until done.") &&
		messages.slice(question).filter((m) => m.role === "tool").length === questionRequests - 2;
	const repair = JSON.stringify(messages.at(question)).includes("Your answer was refused");
	if (
		names !== (last || repair ? "end,reply" : "end,find,follow,history,learning,open,reply,search")
	) {
		throw new Error("Wrong tools for an addressed question");
	}
	if (last && !JSON.stringify(messages.at(-1)).includes("Final request.")) {
		throw new Error("Missing final request");
	}
	return { messages, last };
}
function repairAnswer(content: string, messages: unknown[]) {
	if (content.includes("Final request.")) {
		const request = JSON.stringify(messages.at(-2));
		if (request.includes("Your answer was refused")) {
			if (
				request.includes("notAllowed") &&
				request.includes("Readers cannot open https://notes.invalid/private")
			) {
				return { words: "The build passed." };
			}
			if (request.includes("stale")) {
				return { words: "The work changed." };
			}
			throw new Error("Missing refusal reason");
		}
	}
}
// What the model answers without a look at anything else.
function fixedAnswer(content: string, tries: boolean, last: boolean) {
	if (content.includes("Where is the build?")) {
		return { words: "See [this build](https://notes.invalid/private)." };
	}
	if (content.includes("Has the work changed?")) {
		return { words: "The work has changed." };
	}
	if (content.includes("Try until done.")) {
		return { words: " " };
	}
	if (last || (tries && content.includes("Your answer was empty."))) {
		return { name: "open", arguments: { item: "item:42", partType: "ci_job" } };
	}
	if (content.includes("Why is this empty?") || content.includes("Your answer was empty.")) {
		return { words: " " };
	}
	if (content.includes("Stop before sending.")) {
		return { words: "Do not send." };
	}
	if (content.includes("Check the image.")) {
		return {
			name: "open",
			arguments: { item: "item:42", partType: "attachment", partKey: "shot", as: "picture" },
		};
	}
	if (content.includes("Did the nightly build pass?")) {
		return {
			name: "end",
			arguments: { reason: "I answered." },
			words: "The nightly build passed.",
		};
	}
}
function answer(raw: string, image: typeof png) {
	const { messages, last } = requestOf(raw);
	if (raw.includes(image.data)) {
		if (messages.at(-2)?.role !== "tool" || messages.at(-1)?.role !== "user") {
			throw new Error("Image split a tool call from its result");
		}
		return { words: "Image checked." };
	}
	const latest = messages.findLast((m) => m.role === "user");
	const content = JSON.stringify(latest);
	const repair = repairAnswer(content, messages);
	if (repair !== undefined) {
		return repair;
	}
	checkFeedback(raw, content);
	const fixed = fixedAnswer(content, last || raw.includes("Try until done."), last);
	if (fixed !== undefined) {
		return fixed;
	}
	if (
		content.includes("You: ") &&
		content.includes("The build has no test.") &&
		!JSON.stringify(messages).includes("Say that it is no longer there.")
	) {
		throw new Error("Missing rule for words without a source");
	}
	if (content.includes("Which practices do we use?")) {
		return JSON.stringify(messages.at(-1)).includes("Name the retry")
			? { words: "You use one practice." }
			: { name: "learning", arguments: {} };
	}
	const elsewhere = placed(content, messages);
	if (elsewhere !== undefined) {
		return elsewhere;
	}
	if (content.includes("No answer needed.")) {
		return { name: "end", arguments: { reason: "They asked for silence." } };
	}
	if (messages.at(-1)?.role !== "tool") {
		return { name: "open", arguments: { item: "item:42", partType: "ci_job" } };
	}
	return answerFromChecks(content, messages);
}
function answerFromChecks(content: string, messages: { role: string }[]) {
	if (content.includes("Did CI pass?")) {
		return { words: "CI passed." };
	}
	// The other thread is a conversation of its own. Its answer comes here as news.
	const previous =
		messages.every((m) => m.role !== "assistant" || !JSON.stringify(m).includes("CI passed.")) &&
		content.includes("You: ") &&
		content.includes("CI passed.");
	if (previous && content.includes("Which check passed?")) {
		return { words: "CI." };
	}
	if (previous && content.includes("Did that check fail?")) {
		return { words: "No." };
	}
	throw new Error("Missing addressed question or previous answer");
}
const write = (place: string, more: object = {}) => ({
	name: "reply",
	arguments: { place, text: `Said ${place}.`, ...more },
});
// Where the model writes, by what the person asks.
function placed(content: string, messages: unknown[]) {
	const refused = JSON.stringify(messages.at(-1));
	if (content.includes("Tell the people of the other thread.")) {
		return refused.includes("have not heard of this thread")
			? write("thread", { thread: "10" })
			: write("thread", { thread: "99" });
	}
	if (content.includes("Please tell the whole channel.")) {
		return write("top", { asked: "tell the whole channel" });
	}
	if (content.includes("Is the door open?")) {
		return refused.includes("Nobody asked you to tell everybody")
			? { words: "It is open." }
			: write("both", { asked: "tell the whole channel" });
	}
	if (content.includes("Everybody sees this question.")) {
		return write("top");
	}
}
const said = (by: string | undefined, text: string) => ({
	...(by === undefined ? {} : { by }),
	at: "2026-04-04T12:00:00Z",
	text,
});
async function heard(
	env: Env,
	{ owner, thread, since }: z.infer<typeof call>["body"],
	everybody: boolean,
) {
	const { tool } = await env.RECEIVER.getByName("test").inspect();
	// Work that the next turn must compare, each with one message.
	const more =
		tool?.at(-1)?.details === "slow"
			? Array.from({ length: 48 }, (_, n) => ({ item: String(100 + n), id: "a", words: "0" }))
			: [];
	return ok({
		state: "read",
		read: `2026-04-04T12:00:00Z|${String(thread)}`,
		more: false,
		fromTop: everybody,
		items: ["42", ...more.map(({ item }) => item)],
		// A new conversation in an old thread hears what Hephaestus said there.
		here:
			owner.address === "shared:42" || since !== undefined
				? []
				: [said(undefined, "The build has no test.")],
		top: since === undefined ? [said("Mia", "The release is today.")] : [],
		others: [
			{
				thread: thread === "9" ? "10" : "9",
				item: "42",
				messages: 2,
				// The tool gives no name to these two people.
				first: { ...said(undefined, "About the build"), who: thread === "9" ? "8" : "tool:9" },
				last: said(undefined, thread === "9" ? "CI." : "CI passed."),
			},
		],
		told: [...(await told(env, ...(since === undefined ? ["top"] : []), "other")), ...more],
	});
}
// The server has no copy of the comment, and the tool gives no answer. Or the server itself fails.
async function down(env: Env) {
	const { tool } = await env.RECEIVER.getByName("test").inspect();
	const mode = tool?.at(-1)?.details;
	if (mode === "broken") {
		throw new Error("The server failed");
	}
	return mode === "away";
}
// A part that is no comment, such as a job or an attachment.
async function other(
	env: Env,
	key: string,
	body: z.infer<typeof call>["body"],
	partType: "ci_job" | "attachment",
) {
	await record(env, "open", key, { input: body.input, turn: body.turn, cause: body.cause });
	const { tool } = await env.RECEIVER.getByName("test").inspect();
	return ok({
		state: "opened",
		item: "item:42",
		partType,
		// The answer of this call shows a comment of another tool.
		...(tool?.at(-1)?.details === "other"
			? { told: [{ item: "77", id: "linked", words: "0" }] }
			: {}),
		...(partType === "attachment" ? { partKey: "shot", image: env.IMAGE } : {}),
		kind: "pull_request",
		common: "pull_request",
		instructions: "",
		filterHelp: "",
		partTypes: {},
		relations: {},
		version: "v1",
		evidence: "check",
		content: [
			{
				partType,
				partKey: partType === "attachment" ? "shot" : "CI",
				version: "v1",
				format: "text",
				content: "passed",
			},
		],
	});
}
async function open(env: Env, key: string, body: z.infer<typeof call>["body"]) {
	const receiver = env.RECEIVER.getByName("test");

	const part = z.object({ partType: z.enum(["ci_job", "attachment"]) }).safeParse(body.input);
	if (part.success) {
		return other(env, key, body, part.data.partType);
	}
	await record(env, "question", key, {
		input: body.input,
		cause: body.cause,
		turn: body.turn,
	});
	if (await down(env)) {
		return ok({ state: "gap", reason: "unavailable", away: true });
	}
	const input = z
		.object({
			item: z.literal("item:42"),
			partType: z.literal("comment"),
			partKey: z.enum(["review:11", "1712345678.012345", "11"]),
			version: z.string(),
		})
		.parse(body.input);
	if (input.version === "stopping") {
		await receiver.record("stopping", z.object({ id: z.uuid() }).parse(body.cause).id, "");
		await scheduler.wait(1000);
	}
	if (input.version === "stop-send" || input.version === "remove-copy") {
		await receiver.record(
			"cancelReply",
			z.object({ id: z.uuid() }).parse(body.cause).id,
			input.version,
		);
	}
	if (input.version === "paused-read") {
		const { id } = z.object({ id: z.uuid() }).parse(body.cause);
		await receiver.record("denied", id, input.version);
		const { ready } = await receiver.inspect();
		if (ready?.some((r) => r.key === id) !== true) {
			return Response.json({ ok: false, reason: "workspacePaused" });
		}
	}
	if (["budget", "unbound", "workspacePaused", "early"].includes(input.version)) {
		await receiver.record("denied", z.object({ id: z.uuid() }).parse(body.cause).id, input.version);
	}
	const unable = ["ambiguous", "blocked", "misnamed", "revoked", "unavailable"];
	await receiver.record(
		"permission",
		key,
		unable.includes(input.version) ? input.version : "allowed",
	);
	if (input.version === "withdrawn") {
		return ok({ state: "gap", reason: "refused" });
	}
	const versions: Record<string, string> = {
		"stop-send": "Stop before sending.",
		"remove-copy": "Stop before sending.",
		image: "Check the image.",
		privateLink: "Where is the build?",
		stale: "Has the work changed?",
		empty: "Why is this empty?",
		repeated: "Try until done.",
		silent: "No answer needed.",
		beside: "Did the nightly build pass?",
		elsewhere: "Tell the people of the other thread.",
		wide: "The codeword is heron. Please tell the whole channel.",
		unasked: "The codeword is heron. Is the door open?",
		everybody: "Everybody sees this question.",
		practice: "Which practices do we use?",
	};
	return ok({
		...input,
		state: "opened",
		kind: "pull_request",
		common: "pull_request",
		instructions: "",
		filterHelp: "",
		partTypes: {},
		relations: {},
		version: input.version === "v2" ? "v1" : input.version,
		told: await told(env, input.partKey),
		...(input.version === "truncated" ? { gap: "incomplete", cursor: "1" } : {}),
		evidence: "comment",
		content: [
			{
				partType: "comment",
				partKey: input.partKey,
				version: input.version === "v2" ? "v1" : input.version,
				format: "text",
				content:
					versions[input.version] ??
					{
						"review:11": "Did CI pass?",
						"1712345678.012345": "Which check passed?",
						"11": "Did that check fail?",
					}[input.partKey],
			},
		],
	});
}
async function payment(env: Env, { op, key, body }: z.infer<typeof call>) {
	const receiver = env.RECEIVER.getByName("test");
	const { id } = z.object({ id: z.uuid() }).parse(body.cause);
	await receiver.record(op, key, id);
	if (op === "reserve") {
		const state = await receiver.inspect();
		const denial = state.denied?.find((r) => r.key === id);
		if (denial && state.ready?.some((r) => r.key === id) !== true) {
			if (denial.details === "early") {
				await receiver.record("ready", id, "");
				await env.ROOM.getByName("test").control(at, "resume");
				return Response.json({ ok: false, reason: "unbound" });
			}
			return Response.json({ ok: false, reason: denial.details });
		}
		return ok(granted({ maxOutput: 2048, imageTokens: 4096 }));
	}
	return op === "dispatch" ? ok(permission) : ok({ recorded: true });
}
async function receipt(env: Env, key: string, reply: string | undefined) {
	const receiver = env.RECEIVER.getByName("test");
	await record(env, "receipt", key, reply);
	const records = await receiver.inspect();
	if (records.cancelReply?.some((row) => reply === `reply:${row.key}`) === true) {
		await receiver.record("checking", key, "");
		await scheduler.wait(1000);
	}
	const sent = records.reply?.some((row) => row.key === reply);
	return ok({ state: sent === true ? "pending" : "missing" });
}
async function available(env: Env) {
	const receiver = env.RECEIVER.getByName("test");
	const state = await receiver.inspect();
	const own = ["9", "10", "11"].map((thread) => ({
		thread,
		key: `internal-key-${thread}`,
		name: "comment",
		at: "2026-03-01T10:00:00Z",
		text: `Earlier on thread ${thread}.`,
	}));
	const answerThread = {
		reach: ["TOP", "BOTH"],
		name: "slack.reply",
		operation: "REPLY",
		words: "Answer the thread.",
		inputs: [],
		own,
	};
	const edit = { name: "edit", operation: "EDIT", words: "Edit a comment.", inputs: [], own };
	const phase = state.permission?.at(-1)?.details ?? "";
	switch (phase) {
		case "revoked":
		case "unavailable": {
			if (await receiver.record(`offered-${phase}`, "first", "")) {
				return ok({ offers: [answerThread, edit] });
			}
			return phase === "revoked"
				? ok({ offers: [edit] })
				: Response.json({ ok: false, reason: "gone" });
		}
		case "ambiguous": {
			return ok({ offers: [answerThread, { ...answerThread, name: "other" }] });
		}
		case "misnamed": {
			return ok({ offers: [{ ...edit, name: "reply" }] });
		}
		case "blocked": {
			return ok({ offers: [] });
		}
		default: {
			return ok({ offers: [answerThread, edit] });
		}
	}
}
function picture(input: unknown) {
	z.object({
		session: z.literal(at.address),
		matter: z.strictObject({ kind: z.literal("item"), id: z.literal("42") }),
	}).parse(input);
	const hidden = {
		state: "open",
		revision: "head",
		finding: { statement: "hidden-finding" },
	};
	return ok({
		matter: { kind: "item", id: "42" },
		preferences: [{ person: "7", words: "One sentence, please." }],
		item: {
			n: 3,
			revision: "head",
			entries: [],
			problems: [
				{ ...hidden, personal: true },
				{ ...hidden, revision: "earlier" },
				{ ...hidden, state: "withdrawn" },
				{
					...hidden,
					id: "internal-key",
					people: ["internal-key"],
					finding: {
						practice: "Retry",
						severity: "MAJOR",
						statement: "The check needs steps.",
						quotes: [],
					},
				},
			],
		},
	});
}
async function control(request: Request, env: Env) {
	const receiver = env.RECEIVER.getByName("test");
	if (request.method === "DELETE") {
		return Response.json(await env.ROOM.getByName("test").control(at, "stop"));
	}
	if (new URL(request.url).pathname === "/edit") {
		const id = new URL(request.url).searchParams.get("id") ?? "";
		return Response.json(await receiver.record("edited", id, ""));
	}
	if (new URL(request.url).pathname === "/tool") {
		const mode = new URL(request.url).searchParams.get("mode") ?? "";
		return Response.json(await receiver.record("tool", "mode", mode));
	}
	if (new URL(request.url).pathname === "/beside") {
		const { room, gap, sent } = z
			.object({
				room: z.string(),
				gap: z.number(),
				sent: z.tuple([z.string(), z.string().optional()]),
			})
			.parse(await request.json());
		return Response.json(await env.ROOM.getByName(room).beside(gap, ...sent));
	}
	if (new URL(request.url).pathname === "/alarm") {
		return Response.json(await env.ROOM.getByName("test").nextAlarm());
	}
	if (new URL(request.url).pathname === "/remembers") {
		const { searchParams } = new URL(request.url);
		return Response.json(
			await env.ROOM.getByName("test").remembers(searchParams.get("words") ?? "CI passed."),
		);
	}
	if (new URL(request.url).pathname === "/resume") {
		const state = await receiver.inspect();
		const last = state.denied?.at(-1);
		if (last) {
			await receiver.record("ready", last.key, "");
		}
		return Response.json(await env.ROOM.getByName("test").control(at, "resume"));
	}
	if (new URL(request.url).pathname === "/status") {
		return Response.json(await env.ROOM.getByName("test").control(at, "status"));
	}
	if (new URL(request.url).pathname === "/erase") {
		return Response.json(await env.ROOM.getByName("test").control(at, "erase"));
	}
	return Response.json(
		request.method === "POST"
			? await env.ROOM.getByName(
					new URL(request.url).pathname === "/place" ? "place" : "test",
				).admit(await request.text())
			: await receiver.inspect(),
	);
}
async function say(env: Env, key: string, request: unknown) {
	const receiver = env.RECEIVER.getByName("test");
	const { text } = z.object({ text: z.string() }).parse(request);
	if (text.includes("notes.invalid/private") || text.startsWith("The work ")) {
		await receiver.record("refused", key, JSON.stringify(request));
		return ok(
			text.startsWith("The work ")
				? { ok: false, reason: "stale", n: 4, news: [] }
				: {
						ok: false,
						reason: "notAllowed",
						why: "Readers cannot open https://notes.invalid/private",
						n: 3,
						news: [],
					},
		);
	}
	await record(env, "reply", key, request);
	return ok({ ok: true });
}
async function java(env: Env, { op, key, body }: z.infer<typeof call>) {
	const receiver = env.RECEIVER.getByName("test");
	if (op === "reserve" || op === "dispatch" || op === "settle") {
		return payment(env, { op, key, body });
	}
	if (op === "offers") {
		return available(env);
	}
	if (op === "news") {
		await env.RECEIVER.getByName("test").record("news", key, JSON.stringify(body));
		const { question } = await env.RECEIVER.getByName("test").inspect();
		return heard(env, body, question?.at(-1)?.details.includes("everybody") === true);
	}
	if (op === "told") {
		return compared(env, key, body.told ?? []);
	}
	if (op === "learning") {
		if (body.owner.address !== at.address && body.item === undefined) {
			return Response.json({ ok: false, reason: "invalid" });
		}
		return ok({
			workspace: "Team",
			entries: [
				{
					id: "retry",
					type: "PRACTICE",
					title: "Name the retry",
					summary: "Steps.",
					link: "https://hephaestus.example.test/w/team/learning/resources/retry",
				},
			],
		});
	}
	if (op === "open") {
		return open(env, key, body);
	}
	if (body.op === "look") {
		return picture(body.request);
	}
	if (op === "receipt") {
		return receipt(env, key, body.key);
	}
	if (op === "decided") {
		const state = await receiver.inspect();
		if (state.stopping?.some((row) => row.key === key) === true) {
			await record(env, "stopConfirm", key, body.id);
		}
		await record(env, "done", key, {
			id: body.id,
			turn: z.uuid().parse(body.turn),
			end: questionEnd.parse({ outcome: body.outcome, reason: body.reason }),
		});
		return ok({ recorded: true });
	}
	return say(env, key, body.request);
}
const worker = {
	async fetch(request: Request, env: Env) {
		const receiver = env.RECEIVER.getByName("test");
		if (new URL(request.url).hostname === "provider") {
			const raw = await request.text();
			const result = answer(raw, env.IMAGE);
			await receiver.record("provider", await sha(raw), JSON.stringify(result));
			return new Response(modelStream(raw, result), {
				headers: { "content-type": "text/event-stream" },
			});
		}
		if (new URL(request.url).hostname === "java") {
			return java(env, call.parse(await request.json()));
		}
		return control(request, env);
	},
};
export default worker;
export { Receiver } from "./receiver.ts";
