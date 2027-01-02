import { z } from "zod";
import type { Together } from "#src/mentoring/sessions/together/contract.ts";
import type { Address, Readers } from "#src/mentoring/sessions/together/forms.ts";
import { id } from "#src/platform/runtime/schema.ts";
import {
	javaRequest,
	sha,
	type Env,
	type SessionBinding,
} from "#src/platform/runtime/transport.ts";
import type { Java as Wire } from "#src/reviews/workflows/contract/boundary.ts";
import type {
	Comparison,
	DueFeedback,
	PlaceNews,
	RecurringFeedback,
	Subject,
	Told,
} from "#src/reviews/workflows/contract/session.ts";

import { RefusedError } from "./refused.ts";

const line = z.strictObject({
	by: z.string().optional(),
	who: id.optional(),
	at: z.string(),
	text: z.string(),
});
const told = z.strictObject({
	item: id,
	id,
	words: z.string(),
	size: z.int().positive().optional(),
	who: id.optional(),
}) satisfies z.ZodType<Told>;
export const comparison = z.strictObject({
	gone: z.array(told),
	compared: z.array(id),
	unread: z.array(id),
	away: z.array(z.strictObject({ item: id, until: z.iso.datetime().optional() })),
}) satisfies z.ZodType<Comparison>;
export const news = z.discriminatedUnion("state", [
	z.strictObject({
		state: z.literal("read"),
		read: z.string(),
		more: z.boolean(),
		fromTop: z.boolean(),
		items: z.array(id),
		here: z.array(line),
		top: z.array(line),
		others: z.array(
			z.strictObject({
				thread: id,
				item: id,
				messages: z.int().positive(),
				first: line,
				last: line,
			}),
		),
		told: z.array(told),
	}),
	z.strictObject({ state: z.literal("unavailable") }),
]) satisfies z.ZodType<PlaceNews>;
const opened = z.strictObject({ open: z.array(z.boolean()) });
const goal = z.strictObject({
	id,
	words: z.string().optional(),
	competency: z.string().optional(),
	startedBy: z.enum(["person", "hephaestus"]),
	state: z.enum(["active", "reached", "ended"]),
});
export const profile = z.strictObject({
	goals: z.array(goal),
	preferences: z.array(
		z.strictObject({
			on: z.union([z.literal("always"), z.strictObject({ kind: id, id })]),
			words: z.string(),
		}),
	),
	note: z.strictObject({ text: z.string(), revision: z.int().positive() }).optional(),
	app: z.url(),
});
export const offers = z.strictObject({
	offers: z.array(
		z.strictObject({
			name: id,
			operation: id.optional(),
			// Where an answer can show besides its thread.
			reach: z.array(z.enum(["TOP", "BOTH"])).optional(),
			words: z.string(),
			inputs: z.array(z.strictObject({ name: id, words: z.string(), required: z.boolean() })),
			own: z.array(
				z.strictObject({
					key: id,
					name: id,
					at: z.string(),
					thread: id.optional(),
					text: z.string().optional(),
				}),
			),
		}),
	),
});
export const refusals = z.strictObject({
	requests: z.array(z.strictObject({ id, offered: z.boolean() })),
	read: z.int().positive().optional(),
});
const subjectNow = z.discriminatedUnion("state", [
	z.strictObject({ state: z.enum(["open", "changed"]), words: z.string().optional() }),
	z.strictObject({ state: z.literal("unavailable") }),
]);
// `items` names the work that the text is about. Without it, some of that work has no name for this person.
const observed = z.strictObject({
	found: z.boolean(),
	text: z.string(),
	items: z.array(id).optional(),
});
const due = z.strictObject({
	due: z
		.strictObject({
			id,
			name: z.string(),
			question: z.string(),
			work: z.array(
				z.strictObject({
					item: id,
					name: z.string().optional(),
					at: z.string(),
					answer: z.string(),
					statements: z.array(z.string()),
				}),
			),
		})
		.optional(),
}) satisfies z.ZodType<{ due?: DueFeedback }>;
const saved = z.strictObject({ saved: z.boolean(), refused: z.string().optional() });
export const parts = (address: Address) => {
	const at = address.indexOf(":");
	return { kind: address.slice(0, at), subject: address.slice(at + 1) };
};
export const recorded = z.strictObject({ recorded: z.literal(true) });
const single = z.enum(["reply", "review", "profile", "recurring", "ended"]);

// What one session asks of Java. Java decides access; a refusal is an answer, not an error.
export class Java {
	readonly env: Env;
	readonly address: Address;
	readonly binding: SessionBinding;
	private readonly request: typeof javaRequest;
	private readonly item?: string;
	constructor(env: Env, workspace: string, address: Address, request = javaRequest, item?: string) {
		this.request = request;
		this.item = item;
		this.env = env;
		this.address = address;
		const { kind, subject } = parts(address);
		this.binding = {
			workspace,
			// A personal session acts for its person. Every other session acts as Hephaestus.
			principal:
				kind === "personal" ? `account:${subject.slice(subject.indexOf("/") + 1)}` : "system",
			owner: `session:${address}`,
			generation: 1,
			audience: kind === "personal" ? "PERSONAL" : "OPERATIONAL",
		};
	}
	// People talk in a place that can hold several items. What a question reads and writes belongs to its item.
	on(item: string) {
		return new Java(this.env, this.binding.workspace, this.address, this.request, item);
	}
	// The person of a personal session. Every other session has none.
	get person() {
		const { kind, subject } = parts(this.address);
		return kind === "personal" ? subject.slice(subject.indexOf("/") + 1) : undefined;
	}
	get owner() {
		return { kind: "session" as const, address: this.address };
	}
	private get scope() {
		return { owner: this.owner, ...(this.item === undefined ? {} : { item: this.item }) };
	}
	async call<T>(op: keyof Wire, input: object, schema: z.ZodType<T>, key?: string) {
		const body = { ...this.scope, ...input };
		const response = await this.request(
			this.env,
			this.binding,
			op,
			key ?? (await sha(JSON.stringify([this.binding.workspace, op, body]))),
			body,
		);
		if (!response.ok) {
			throw new RefusedError(response.reason);
		}
		return schema.parse(response.value);
	}
	// One operation of the database for sessions that work together. Its answer is the
	// operation's own: Java checked it, and the session gives it to the model as data.
	async together<K extends keyof Together>(op: K, key: string, request: Together[K]["request"]) {
		const response = await this.request(this.env, this.binding, "together", key, {
			...this.scope,
			op,
			key,
			request,
		});
		if (!response.ok) {
			throw new RefusedError(response.reason);
		}
		// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- Java owns this answer and checked it
		return response.value as Together[K]["response"];
	}
	// A call whose answer was lost, as it was. A refusal is its answer.
	async again(op: string, key: string, request: object) {
		const own = single.safeParse(op);
		const response = await this.request(
			this.env,
			this.binding,
			own.success ? own.data : "together",
			key,
			own.success ? { owner: this.owner, ...request } : { owner: this.owner, op, key, request },
		);
		return response.ok ? response.value : { refused: response.reason };
	}
	// May every reader of the circle open what each of these allows? Not known is no.
	async opens(circle: Readers, of: readonly Readers[]) {
		const { open } = await this.call("opens", { circle, of }, opened);
		return of.map((_, index) => open[index] === true);
	}
	async profile() {
		return this.call("profile", {}, profile);
	}
	async checks(
		request: { op: "list"; since?: string; limit?: number } | { op: "one"; id: string },
	) {
		return this.call("checks", { request }, observed);
	}
	// The feedback that the person's page needs now.
	async due() {
		const now = await this.call("recurring", {}, due);
		return now.due;
	}
	async keep(
		request: { feedback: RecurringFeedback; looked: readonly string[] | undefined },
		key: string,
	) {
		return this.call("recurring", request, saved, key);
	}
	async about(subject: Subject, key: string) {
		return this.call("about", { subject }, subjectNow, key);
	}
}
