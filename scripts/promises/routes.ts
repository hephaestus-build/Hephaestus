/** Asks the operations of the API description as one person. */
import { strict as assert } from "node:assert";
import { setTimeout as sleep } from "node:timers/promises";

import {
	OPERATIONS,
	requestFor,
	SIGN_IN,
	type Input,
	type Operation,
	type Request,
} from "./api-description.ts";
import type { Answer, Person } from "./server.ts";

/** The values to ask with for each path or required query parameter, by its name in the API description. */
export type Ids = Readonly<Record<string, string | readonly string[]>>;

export type Values = Readonly<Record<string, string>>;

export interface Read extends Answer {
	route: string;
}

const AT_ONCE = 8;

/** Does `work` for each item, eight at a time. */
async function each<T>(items: Iterable<T>, work: (item: T) => Promise<void>): Promise<void> {
	const queue = [...items].values();
	await Promise.all(
		Array.from({ length: AT_ONCE }, async () => {
			for (const item of queue) {
				await work(item);
			}
		}),
	);
}

async function ask(
	person: Person,
	method: string,
	{ at, body, headers }: Partial<Request> & { at: string },
): Promise<Answer> {
	const answer = await person.request(method, at, body, headers);
	// An answer that failed shows nothing, so a search in it proves nothing.
	assert.ok(answer.status < 500 && answer.status !== 429, `${method} ${at}: ${answer.status}`);
	return answer;
}

/** Every way to give each of `names` one of its values. */
function combinations(names: readonly string[], ids: Ids): Values[] {
	let made: Values[] = [{}];
	for (const name of names) {
		const values = [ids[name] ?? []].flat();
		made = made.flatMap((chosen) => values.map((value) => ({ ...chosen, [name]: value })));
	}
	return made;
}

/**
 * Asks every read whose required parameters `ids` can fill, and `more` addresses whose optional parameters matter.
 * `notAsked` names the other routes.
 */
export async function readEverything(
	person: Person,
	ids: Ids,
	more: readonly string[] = [],
): Promise<{ answers: Read[]; notAsked: string[] }> {
	const notAsked = [SIGN_IN];
	const requests: { route: string; at: string }[] = more.map((at) => ({ route: at, at }));
	for (const operation of OPERATIONS.filter(({ method }) => method === "GET")) {
		const needed = operation.parameters
			.filter((parameter) => parameter.required && parameter.in !== "header")
			.map(({ name }) => name);
		if (needed.some((name) => ids[name] === undefined)) {
			notAsked.push(operation.route);
			continue;
		}
		for (const values of combinations(needed, ids)) {
			requests.push({
				route: operation.route,
				...requestFor(operation, ({ name }) => values[name]),
			});
		}
	}
	const answers: Read[] = [];
	await each(requests, async ({ route, at }) => {
		answers.push({ route, ...(await ask(person, "GET", { at })) });
	});
	return { answers, notAsked };
}

/** One request twice, with the values that `first` and `second` give. */
export interface Pair {
	operation: Operation;
	/** The input that the two requests are about. */
	input?: Input;
	first: Values;
	second: Values;
	valueOf: (values: Values, operation: Operation, input: Input) => string | undefined;
	/** The requests also name something that only this person has, so another person would hear about that first. */
	onlyThisPerson?: boolean;
}

/** Refusals for another cause than the thing: the form, the person, the version, a limit, or a failure of the server. */
const OTHER_CAUSE = /^(?:400|401|403|409|412|422|428|429|5)/u;

type Asker = Pick<Person, "request">;

/** The answer once the server is no longer busy with another request about the same person or workspace. */
async function settled(person: Asker, method: string, { at, body, headers }: Request) {
	let answer = await person.request(method, at, body, headers);
	for (let tries = 1; answer.status === 503 && tries < 6; tries += 1) {
		await sleep(250);
		answer = await person.request(method, at, body, headers);
	}
	return answer;
}

/**
 * Sends both requests of each pair as `person`. `different` has the pairs whose answers differ in more than the values,
 * and `hidden` those that the server refused for another cause, so that their answers say nothing about the thing.
 *
 * One person may send only so many requests of some kinds. After that limit, `another` gives a person who may do and read
 * the same, and that person sends both requests of the pair. The pairs of `onlyThisPerson` go first, and to nobody else.
 */
export async function tellsApart(
	person: Asker,
	pairs: readonly Pair[],
	another?: () => Promise<Asker>,
): Promise<{ different: string[]; hidden: string[] }> {
	const different: string[] = [];
	const hidden: string[] = [];
	const askers = [Promise.resolve(person)];
	const inOrder = pairs.toSorted(
		(one, other) => Number(other.onlyThisPerson ?? false) - Number(one.onlyThisPerson ?? false),
	);
	await each(inOrder, async ({ operation, input, first, second, valueOf, onlyThisPerson }) => {
		const asked = Object.keys(first)
			.map((kind) => [first[kind] ?? "", second[kind] ?? ""])
			.filter(([one, other]) => one !== other)
			.flat();
		const answerTo = async (asker: Asker, values: Values) => {
			const request = requestFor(operation, (one) => valueOf(values, operation, one), input);
			const { status, text } = await settled(asker, operation.method, request);
			return `${status} ${without(asked, text)}`;
		};
		const answersTo = async (asker: Asker) => [
			await answerTo(asker, first),
			await answerTo(asker, second),
		];
		let [one = "", other = ""] = await answersTo(person);
		if (another !== undefined && onlyThisPerson !== true) {
			for (let turn = 1; [one, other].some((answer) => answer.startsWith("429")); turn += 1) {
				assert.ok(turn < 5, `${operation.name}: each person is at a limit`);
				// The pairs that meet the limit at the same time share the next person.
				askers[turn] ??= another();
				[one = "", other = ""] = await answersTo(await (askers[turn] ?? person));
			}
		}
		const about = `${operation.name} ${input === undefined ? "" : `${input.in} ${input.name}`}`;
		if (OTHER_CAUSE.test(other)) {
			hidden.push(`${about}: ${other.slice(0, 160)}`);
		}
		if (one !== other) {
			different.push(`${about}: ${one.slice(0, 200)} != ${other.slice(0, 200)}`);
		}
	});
	return { different: different.toSorted(), hidden: hidden.toSorted() };
}

/** The text with "it" for each value, so that two answers can be the same although each names what it was asked for. */
function without(values: readonly string[], text: string): string {
	let told = text
		.replaceAll(/"requestId":"[^"]*"/gu, "")
		.replaceAll(/[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}/gu, "it")
		// A thing that the request made has another number and time than the one before.
		.replaceAll(/(?<="\w*[iI]d":"?)\d+/gu, "it")
		.replaceAll(/\d{4}-\d\d-\d\dT[\d:.]+Z/gu, "it")
		// It counts the changes in the reader's own session, and the requests here make some. Zero says that there is none.
		.replaceAll(/(?<="position":)[1-9]\d*/gu, "it");
	for (const value of values) {
		// The whole value only, and no number of its own: a short number is also a part of other numbers, or a count.
		told = told.replaceAll(
			new RegExp(`(?<![\\w-]|":)${RegExp.escape(value)}(?![\\w-])`, "gu"),
			"it",
		);
	}
	return told;
}

/**
 * Tries each of `operations` as `person` in the workspace, and returns the names of those that the server did not
 * refuse. The requests name no other thing that exists, so a server without a fault changes only what the person may.
 */
export async function notRefused(
	person: Person,
	workspaceSlug: string,
	operations: readonly Operation[],
): Promise<string[]> {
	const names: string[] = [];
	await each(operations, async (operation) => {
		const { status, text } = await ask(
			person,
			operation.method,
			requestFor(operation, ({ name }) => (name === "workspaceSlug" ? workspaceSlug : undefined)),
		);
		// A refusal of the form says nothing about the person.
		assert.notEqual(status, 400, `${operation.name} was not well-formed: ${text}`);
		// Nor does the refusal of a session.
		assert.notEqual(status, 401, `${operation.name} did not take the session`);
		if (status !== 403) {
			names.push(operation.name);
		}
	});
	return names.toSorted();
}
