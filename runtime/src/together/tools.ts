// The tools with which a session works with other sessions. They are the same for each
// kind of session. Each tool is one operation of `contract.ts`; the answer is text.

import {
	defineTool,
	type ToolExecutionApi,
	type ToolExecutionResult,
} from "@earendil-works/pi-durable";
import { arr, bool, obj, oneOf, opt, type Schema, str } from "@earendil-works/pi-schema";

import type { Cause } from "#src/contract/review.ts";

import type { Draft, Together } from "./contract.ts";
import type { Address, Id, Ref, Role, Source, Until } from "./forms.ts";
import { ownerText, pictureText, quote, refText, taskWords } from "./render.ts";

/** What the tools need from the session that carries them. */
export interface Seat<C = ToolExecutionApi> {
	session: Address;
	/** The conversation that the turn runs in. It is a source of every text of the turn. */
	conversation: (call: C) => Promise<Source>;
	cause: (call: C) => Promise<Cause>;
	/**
	 * A key for one write, stored before the write. The same call again in the same turn has
	 * the same key. A different call has another key.
	 */
	key: (call: C, operation: keyof Together, request: object) => Promise<string>;
	/** The answer of a write. The turn keeps it, for a transcript that is built again. */
	done: (call: C, key: string, answer: object) => Promise<void>;
	/** The number of an item as this turn read it, if it read it. */
	seen: (call: C, item: Id) => Promise<{ n: number; revision: string } | undefined>;
	call: <K extends keyof Together>(
		op: K,
		request: Together[K]["request"],
	) => Promise<Together[K]["response"]>;
}

interface Tool<C, P extends object> {
	name: string;
	description: string;
	parameters: Schema<P>;
	/** The answer for the model, in words. */
	run: (a: P, call: C) => Promise<string>;
}
/** A tool as a plain function, and as a registration of the session library. */
const define =
	<C>() =>
	<P extends object>(tool: Tool<C, P>) => ({
		...tool,
		register: (context: (api: ToolExecutionApi) => C) =>
			defineTool({
				name: tool.name,
				description: tool.description,
				parameters: tool.parameters,
				replay: "safe",
				execute: async (a, api): Promise<ToolExecutionResult> => ({
					output: [{ type: "text", text: await tool.run(a, context(api)) }],
				}),
			}),
	});
const kinds = new Set(["personal", "shared", "place", "workspace"]);
const isAddress = (text: string): text is Address => {
	const at = text.indexOf(":");
	return kinds.has(text.slice(0, at)) && text.length > at + 1;
};
function ref(text: string): Ref | undefined {
	const at = text.indexOf(":");
	return at > 0 && text.length > at + 1
		? { kind: text.slice(0, at), id: text.slice(at + 1) }
		: undefined;
}
const isRole = (text: string): text is Role["role"] => ["personal", "shared", "all"].includes(text);
/** `shared:pr-7`, or a role: `personal of item:pr-7`. */
function receiver(text: string): Address | Role | undefined {
	const trimmed = text.trim();
	if (isAddress(trimmed)) {
		return trimmed;
	}
	const [role, of] = trimmed.split(" of ");
	const subject = of === undefined ? undefined : ref(of.trim());
	return role !== undefined && isRole(role) && subject !== undefined
		? { role, of: subject }
		: undefined;
}
function until(text: string | undefined): Until | undefined {
	if (text === undefined || text === "answered" || text === "always") {
		return text ?? "answered";
	}
	const [event, on] = text.split(" on ");
	const subject = on === undefined ? undefined : ref(on.trim());
	return event !== undefined && subject !== undefined
		? { event: event.trim(), on: subject }
		: undefined;
}
/** Every input parsed, or nothing if one is not in the right form. */
function each<I, T>(inputs: readonly I[], parse: (input: I) => T | undefined) {
	const parsed: T[] = [];
	for (const input of inputs) {
		const one = parse(input);
		if (one === undefined) {
			return;
		}
		parsed.push(one);
	}
	return parsed;
}
const forms = `Name a session as personal:<workspace>/<person>, shared:<item>, place:<place> or workspace:<workspace>. Name a subject as item:<id>, place:<id> or workspace:<id>.`;

/** One write: its key is stored before it, and its answer after it. */
const writer =
	<C>(seat: Seat<C>) =>
	async <T extends object>(
		call: C,
		operation: keyof Together,
		request: object,
		run: (key: string) => Promise<T>,
	) => {
		const key = await seat.key(call, operation, request);
		const answer = await run(key);
		await seat.done(call, key, answer);
		return answer;
	};

export function together<C>(seat: Seat<C>) {
	const tool = define<C>();
	const write = writer(seat);
	const owned = async (id: string) => {
		const inbox = await seat.call("inbox", { session: seat.session });
		return inbox.tasks.find((task) => task.id === id);
	};
	const change = async (
		call: C,
		id: string,
		act: (version: number) => Together["task"]["request"],
		done: string,
	) => {
		const task = await owned(id);
		if (task === undefined) {
			return `Refused: ${id} is not a task of yours and was not offered to you.`;
		}
		const request = act(task.version);
		const answer = await write(call, "task", request, async () => seat.call("task", request));
		if (answer.ok) {
			return done;
		}
		const owner = answer.owner === undefined ? "" : ` Its owner is ${ownerText(answer.owner)}.`;
		return `Refused: ${answer.reason}.${owner}`;
	};
	return {
		look: tool({
			name: "look",
			description: `See what runs, what is open and what was said on a subject, before you ask or start something. ${forms}`,
			parameters: obj({ about: str() }),
			run: async (a) => {
				const matter = ref(a.about);
				return matter === undefined
					? `Refused: "${a.about}" is not a subject. ${forms}`
					: pictureText(await seat.call("look", { session: seat.session, matter }), seat.session);
			},
		}),
		send: tool({
			name: "send",
			description: `Tell or ask other sessions. "to" takes sessions, or a role such as "personal of item:pr-7" or "shared of place:repo". To answer a message, give its id in "answers" and leave "to" empty. "expects" is nothing, answer, decision or takeOver. "urgency" is next (default: it wakes the receiver, which reads it after its current turn) or whenThere (it is read with the next wake). "until" is answered (default), always, or an event such as "merged on item:pr-7". "replaces" is the id of your older message that this one corrects. Set "for_person" only when your person asked you to pass this on in their name. ${forms}`,
			parameters: obj({
				to: opt(arr(str())),
				about: arr(str()),
				text: str(),
				expects: oneOf(["nothing", "answer", "decision", "takeOver"]),
				urgency: opt(oneOf(["next", "whenThere"])),
				until: opt(str()),
				answers: opt(str()),
				replaces: opt(str()),
				for_person: opt(str()),
			}),
			run: async (a, api) => {
				const to = each(a.to ?? [], receiver);
				const matters = each(a.about, ref);
				const ends = until(a.until);
				if (to === undefined || matters === undefined || ends === undefined) {
					return `Refused: a receiver, a subject or "until" is not in the right form. ${forms}`;
				}
				const read = await Promise.all(
					matters
						.filter((matter) => matter.kind === "item")
						.map(async (matter) => ({ item: matter.id, at: await seat.seen(api, matter.id) })),
				);
				const madeOn = read.flatMap(({ item, at }) => (at === undefined ? [] : [{ item, ...at }]));
				const message: Draft = {
					to,
					matters,
					text: a.text,
					expects: a.expects,
					urgency: a.urgency ?? "next",
					until: ends,
					sources: [],
					cause: await seat.cause(api),
					...(madeOn.length === 0 ? {} : { madeOn }),
					...(a.answers === undefined ? {} : { answers: a.answers }),
					...(a.replaces === undefined ? {} : { replaces: a.replaces }),
					...(a.for_person === undefined ? {} : { for: a.for_person }),
				};
				const request = {
					from: seat.session,
					conversation: await seat.conversation(api),
					message,
				};
				const answer = await write(api, "send", request, async (key) =>
					seat.call("send", { ...request, key }),
				);
				if (!answer.ok) {
					return answer.reason === "loop"
						? `Refused: ${answer.detail ?? answer.reason}. Do not send it again unless something is new.`
						: `Refused: ${answer.detail ?? answer.reason}. In "answers", give only the id of a message that was sent to you, such as message-1. Correct it and send again.`;
				}
				const deliveries = answer.deliveries.map((one) =>
					one.state === "impossible"
						? `${one.to}: NOT delivered. ${one.reason ?? ""}`
						: `${one.to}: delivered`,
				);
				return [
					`Sent as ${answer.id}. ${deliveries.join(" ")}`,
					...answer.pictures.map((picture) => pictureText(picture, seat.session)),
				].join("\n\n");
			},
		}),
		start_task: tool({
			name: "start_task",
			description: `Start work that you own until it is done or handed over. Call look first: if the same work runs, do not start it again. To correct work of yours that runs, use steer. Set "besides" to the id of a running task, yours or of another session, only if this is different work on the same subject. ${forms}`,
			parameters: obj({ about: arr(str()), text: str(), name: str(), besides: opt(str()) }),
			run: async (a, api) => {
				const matters = each(a.about, ref);
				if (matters === undefined) {
					return `Refused: a subject is not in the right form. ${forms}`;
				}
				const key = `${matters.map(refText).join(",")}|${a.name}`;
				const pictures = await Promise.all(
					matters.map(async (matter) => seat.call("look", { session: seat.session, matter })),
				);
				const tasks = pictures.flatMap((picture) => picture.tasks);
				const running = tasks.filter(
					(task) => task.state === "running" || task.state === "waiting",
				);
				// Another session's task counts too: it may already settle this question.
				if (
					running.length > 0 &&
					!tasks.some((task) => task.key === key) &&
					!running.some((task) => task.id === a.besides)
				) {
					const lines = running.map(
						(task) =>
							`- ${task.id}, ${task.owner === seat.session ? "yours" : `of ${ownerText(task.owner)}`}: ${taskWords(task)}`,
					);
					return `Nothing was started. This runs on the subject already:\n${[...new Set(lines)].join("\n")}\nTo correct a task of yours, call steer. If one of another session settles your question, ask that session with send. If yours is different work, call start_task again with besides set to one of these ids.`;
				}
				const request = {
					by: seat.session,
					key,
					matters,
					text: a.text,
					inputs: [],
					cause: await seat.cause(api),
				};
				const answer = await write(api, "start", request, async () => seat.call("start", request));
				return answer.existing
					? `This work already exists as ${answer.task.id}, owned by ${ownerText(answer.task.owner)}, ${answer.task.state}. Nothing was started.`
					: `Started ${answer.task.id}. You own it.`;
			},
		}),
		steer: tool({
			name: "steer",
			description: "Change the instruction of a task that you own. The newest instruction counts.",
			parameters: obj({ task: str(), text: str() }),
			run: async (a, api) =>
				change(
					api,
					a.task,
					(version) => ({ by: seat.session, task: a.task, version, do: "steer", text: a.text }),
					`The instruction of ${a.task} is changed.`,
				),
		}),
		hand_over: tool({
			name: "hand_over",
			description: `Offer a task that you own to another session, with the reason. You stay responsible until it accepts. ${forms}`,
			parameters: obj({ task: str(), to: str(), why: str() }),
			run: async (a, api) => {
				const to = a.to.trim();
				return isAddress(to)
					? change(
							api,
							a.task,
							(version) => ({
								by: seat.session,
								task: a.task,
								version,
								do: "handOver",
								to,
								why: a.why,
							}),
							`${a.task} is offered to ${to}. You own it until it accepts.`,
						)
					: `Refused: "${a.to}" is not a session. ${forms}`;
			},
		}),
		answer_offer: tool({
			name: "answer_offer",
			description:
				"Accept or decline a task that was offered to you. Give the reason when you decline.",
			parameters: obj({ task: str(), accept: bool(), why: opt(str()) }),
			run: async (a, api) =>
				change(
					api,
					a.task,
					(version) =>
						a.accept
							? { by: seat.session, task: a.task, version, do: "accept" }
							: { by: seat.session, task: a.task, version, do: "decline", why: a.why ?? "" },
					a.accept ? `You own ${a.task} now.` : `You declined ${a.task}.`,
				),
		}),
		give_back: tool({
			name: "give_back",
			description: "Return a task that was handed over to you to the session that gave it.",
			parameters: obj({ task: str() }),
			run: async (a, api) =>
				change(
					api,
					a.task,
					(version) => ({ by: seat.session, task: a.task, version, do: "giveBack" }),
					`${a.task} is returned.`,
				),
		}),
		finish_task: tool({
			name: "finish_task",
			description:
				'End a task that you own, or say what it waits for. "state" is done, waiting or stopped. "text" is the result, or what it waits for.',
			parameters: obj({ task: str(), state: oneOf(["done", "waiting", "stopped"]), text: str() }),
			run: async (a, api) => {
				const source = await seat.conversation(api);
				return change(
					api,
					a.task,
					(version) => {
						const base = { by: seat.session, task: a.task, version };
						if (a.state === "done") {
							return { ...base, do: "finish", text: a.text, sources: [source] };
						}
						return a.state === "waiting"
							? { ...base, do: "wait", for: a.text }
							: { ...base, do: "stop" };
					},
					`${a.task} is ${a.state}.`,
				);
			},
		}),
		follow: tool({
			name: "follow",
			description: `Get the news of a subject from now on, or stop with stop=true. ${forms}`,
			parameters: obj({ subject: str(), stop: opt(bool()) }),
			run: async (a, api) => {
				const subject = ref(a.subject);
				if (subject === undefined) {
					return `Refused: "${a.subject}" is not a subject. ${forms}`;
				}
				const request = {
					session: seat.session,
					subject,
					...(a.stop === true ? { stop: true as const } : {}),
				};
				await write(api, "follow", request, async () => seat.call("follow", request));
				return a.stop === true ? `You no longer follow ${a.subject}.` : `You follow ${a.subject}.`;
			},
		}),
	};
}

export function mentorOnly<C>(seat: Seat<C>) {
	const tool = define<C>();
	const write = writer(seat);
	return {
		quiet: tool({
			name: "quiet",
			description:
				'Your person said "not now". Give the day until which they want quiet, as YYYY-MM-DD, or leave "until" out when they want it no longer. Every session then writes to them only what is serious. The others learn the day and never the reason. Tell the person so.',
			parameters: obj({ until: opt(str()) }),
			run: async (a, api) => {
				if (a.until !== undefined && !/^\d{4}-\d{2}-\d{2}$/u.test(a.until)) {
					return "Refused: give the day as YYYY-MM-DD, and nothing else.";
				}
				const request = {
					personal: seat.session,
					...(a.until === undefined ? {} : { until: a.until }),
				};
				await write(api, "quiet", request, async (key) => seat.call("quiet", { ...request, key }));
				return a.until === undefined
					? "The quiet is over for every session."
					: `Every session holds back until ${a.until}. Only something serious still goes out.`;
			},
		}),
	};
}

const same = (api: ToolExecutionApi) => api;
export function togetherTools(seat: Seat, personal: boolean) {
	return [
		...Object.values(together(seat)).map((tool) => tool.register(same)),
		...(personal ? Object.values(mentorOnly(seat)).map((tool) => tool.register(same)) : []),
	];
}
