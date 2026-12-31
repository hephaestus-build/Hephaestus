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
const kinds = new Set(["mentor", "work", "place", "workspace"]);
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
const isRole = (text: string): text is Role["role"] => ["mentors", "work", "all"].includes(text);
/** `work:pr-7`, or a role: `mentors of item:pr-7`. */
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
const forms = `Name a session as mentor:<workspace>/<person>, work:<item>, place:<place> or workspace:<workspace>. Name a subject as item:<id>, place:<id> or workspace:<id>.`;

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
	const mentee = seat.session.startsWith("mentor:")
		? seat.session.slice(seat.session.indexOf("/") + 1)
		: undefined;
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
			description: `Tell or ask other sessions. "to" takes sessions, or a role such as "mentors of item:pr-7" or "work of place:repo". To answer a message, give its id in "answers" and leave "to" empty. "expects" is nothing, answer, decision or takeOver. "urgency" is next (default: it wakes the receiver, which reads it after its current turn) or whenThere (it is read with the next wake). "until" is answered (default), always, or an event such as "merged on item:pr-7". "replaces" is the id of your older message that this one corrects. Set "for_person" only when your person asked you to pass this on in their name. ${forms}`,
			parameters: obj({
				to: opt(arr(str())),
				about: arr(str()),
				text: str(),
				expects: oneOf(["nothing", "answer", "decision", "takeOver"]),
				urgency: opt(oneOf(["next", "whenThere"])),
				until: opt(str()),
				answers: opt(str()),
				replaces: opt(str()),
				conversation: opt(str()),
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
					...(a.conversation === undefined ? {} : { conversation: a.conversation }),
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
		brief: tool({
			name: "brief",
			description: `Give another session standing advice. It replaces your earlier briefing to that session whole, so give every point that still applies. Each point is about one person or one subject, and says in "rests_on" what it rests on, such as item:pr-7 or problem:P2. A point says how to work with the person, not what is open on one item. A work session uses a person's points each time it writes to that person. Never put in a point what a person should improve in their own reviews or comments: that is for the person only. Write a point as advice to the other session, without a word about who decides or what you will ask. If a point comes from a private conversation, the person is asked first and sees the exact words. Call this once for each receiver in a turn. ${forms}`,
			parameters: obj({
				to: str(),
				points: arr(
					obj({
						person: opt(str()),
						subject: opt(str()),
						when: opt(str()),
						text: str(),
						rests_on: opt(arr(str())),
					}),
				),
			}),
			run: async (a, api) => {
				const to = receiver(a.to);
				const points = each(a.points, (point) => {
					const subject = point.subject === undefined ? undefined : ref(point.subject);
					// A Mentor speaks for its own person, so each of its points is about them.
					const named = point.person ?? mentee;
					if (mentee !== undefined && named !== mentee) {
						return;
					}
					const about = named === undefined ? subject && { subject } : { person: named };
					const sources = each(point.rests_on ?? [], ref);
					return about && sources && { about, when: point.when ?? "", text: point.text, sources };
				});
				if (to === undefined || points === undefined) {
					return `Refused: name the receiver, and for each point a person or a subject. A Mentor writes only about its own person. ${forms}`;
				}
				const request = {
					from: seat.session,
					to,
					conversation: await seat.conversation(api),
					points,
				};
				const answer = await write(api, "brief", request, async () => seat.call("brief", request));
				if (answer.ok) {
					const withheld = answer.withheld.map(
						(one) =>
							` ${one.from} does not get ${quote(answer.briefing.points.find((point) => point.id === one.point)?.text ?? "")}: a reader there may not open what it rests on.`,
					);
					return `The briefing is written as version ${String(answer.briefing.version)}. Everybody who reads the receiver can read it.${withheld.join("")}`;
				}
				if (answer.reason === "personal") {
					return "Refused: a point rests on a result that is for one person only. That never goes into a briefing. Tell the person in private.";
				}
				return answer.proposal.state === "asked"
					? `Proposed, not written yet. ${answer.proposal.person === mentee ? "The person you talk to" : answer.proposal.person} decides: they see the exact words beside your reply, with the choices. Do not call brief again for this in this turn. Do not repeat the words or the choices, and do not ask for permission in your reply. If they asked for this, say in a few words that you will write that way as soon as they confirm the words below. If it is your idea, say so. Do not act as if it is decided.`
					: "Refused: these words come from a conversation that the readers of the receiver may not open, and no one person can release them.";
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
		who_knows: tool({
			name: "who_knows",
			description:
				"Find sessions that know something about a topic, so that you can ask them with send.",
			parameters: obj({ about: str() }),
			run: async (a) => {
				const { sessions } = await seat.call("whoKnows", { session: seat.session, about: a.about });
				return sessions.length === 0
					? "No session that you may ask knows about this."
					: sessions.map((one) => `- ${one.session}: ${one.subject}`).join("\n");
			},
		}),
		open_conversation: tool({
			name: "open_conversation",
			description: `Open one conversation for a few sessions, and people, on one question that they must settle together. Use send with its id in "conversation" to speak in it. Name people as person:<id>. ${forms}`,
			parameters: obj({ members: arr(str()), question: str(), about: arr(str()) }),
			run: async (a, api) => {
				const matters = each(a.about, ref);
				const members = each(a.members, (text) => {
					const member = text.trim();
					if (isAddress(member)) {
						return member;
					}
					return member.startsWith("person:")
						? { person: member.slice("person:".length) }
						: undefined;
				});
				if (matters === undefined || members === undefined) {
					return `Refused: a member or a subject is not in the right form. ${forms}`;
				}
				const request = {
					by: seat.session,
					members,
					question: a.question,
					matters,
				};
				const answer = await write(api, "open", request, async () => seat.call("open", request));
				return answer.ok
					? `Opened ${answer.conversation.id}. It holds only what all its people may open.`
					: `Refused: ${answer.detail ?? answer.reason}.`;
			},
		}),
		close_conversation: tool({
			name: "close_conversation",
			description: "End a joint conversation with its result. Each member gets the result.",
			parameters: obj({ conversation: str(), result: str() }),
			run: async (a, api) => {
				const request = {
					by: seat.session,
					conversation: a.conversation,
					text: a.result,
				};
				await write(api, "close", request, async () => seat.call("close", request));
				return `${a.conversation} is closed.`;
			},
		}),
	};
}

/** After a review, a Mentor says what it adds for its person. It is read with every other voice before the work session writes. */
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
					mentor: seat.session,
					...(a.until === undefined ? {} : { until: a.until }),
				};
				await write(api, "quiet", request, async (key) => seat.call("quiet", { ...request, key }));
				return a.until === undefined
					? "The quiet is over for every session."
					: `Every session holds back until ${a.until}. Only something serious still goes out.`;
			},
		}),
		advise: tool({
			name: "advise",
			description:
				'After a review of an item of your person, say what you add: "nothing", "consider" with a text for the work session, or "wait" with what to wait for. Everybody who reads the work session can read it, so a text from a private conversation needs the person\'s release first (use brief).',
			parameters: obj({
				item: str(),
				add: oneOf(["nothing", "consider", "wait"]),
				text: opt(str()),
				until: opt(str()),
			}),
			run: async (a, api) => {
				const request = {
					item: a.item,
					mentor: seat.session,
					conversation: await seat.conversation(api),
					kind: a.add,
					...(a.text === undefined ? {} : { text: a.text }),
					...(a.until === undefined ? {} : { until: a.until }),
				};
				const answer = await write(api, "advise", request, async (key) =>
					seat.call("advise", { ...request, key }),
				);
				if (answer.ok) {
					return "Recorded. The work session reads it before it writes.";
				}
				return answer.reason === "notReleased"
					? "Not recorded: this comes from a private conversation. Ask the person to release the words with brief, or add nothing."
					: `Refused: ${answer.reason}.`;
			},
		}),
	};
}

const same = (api: ToolExecutionApi) => api;
/** The tools as the session library takes them. A Mentor also gets `advise`. */
export function togetherTools(seat: Seat, mentor: boolean) {
	return [
		...Object.values(together(seat)).map((tool) => tool.register(same)),
		...(mentor ? Object.values(mentorOnly(seat)).map((tool) => tool.register(same)) : []),
	];
}
