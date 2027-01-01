import { z } from "zod";
import type { Java as Wire } from "#src/contract/boundary.ts";
import type { Subject } from "#src/contract/session.ts";
import { equal, id, pin, query, read } from "#src/schema.ts";
import type { Together } from "#src/together/contract.ts";
import type { Address, Readers } from "#src/together/forms.ts";
import { javaRequest, sha, type Env, type SessionBinding } from "#src/transport.ts";

import { RefusedError } from "./refused.ts";

const available = z.strictObject({ state: z.literal("available"), value: pin });
const opened = z.strictObject({ open: z.array(z.boolean()) });
const goal = z.strictObject({
	id,
	words: z.string(),
	startedBy: z.enum(["person", "hephaestus"]),
	practices: z.array(id).optional(),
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
});
export const offers = z.strictObject({
	offers: z.array(
		z.strictObject({
			name: id,
			words: z.string(),
			inputs: z.array(z.strictObject({ name: id, words: z.string(), required: z.boolean() })),
			own: z.array(z.strictObject({ key: id, name: id, at: z.string() })),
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
export const parts = (address: Address) => {
	const at = address.indexOf(":");
	return { kind: address.slice(0, at), subject: address.slice(at + 1) };
};
export const recorded = z.strictObject({ recorded: z.literal(true) });
const single = z.enum(["reply", "review", "profile", "ended"]);

// What one session asks of Java. Java decides access; a refusal is an answer, not an error.
export class Java {
	readonly env: Env;
	readonly address: Address;
	readonly binding: SessionBinding;
	constructor(env: Env, workspace: string, address: Address) {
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
	// The person of a personal session. Every other session has none.
	get person() {
		const { kind, subject } = parts(this.address);
		return kind === "personal" ? subject.slice(subject.indexOf("/") + 1) : undefined;
	}
	get owner() {
		return { kind: "session" as const, address: this.address };
	}
	async call<T>(op: keyof Wire, input: object, schema: z.ZodType<T>, key?: string) {
		const body = { owner: this.owner, ...input };
		const response = await javaRequest(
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
		const response = await javaRequest(this.env, this.binding, "together", key, {
			owner: this.owner,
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
		const response = await javaRequest(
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
	async about(subject: Subject, key: string) {
		return this.call("about", { subject }, subjectNow, key);
	}
	async resolve(work: string, revision: string | null) {
		const { audience } = this.binding;
		const resolved = await this.call("resolve", { work, revision, audience }, available);
		if (
			resolved.value.work !== work ||
			(revision !== null && resolved.value.revision !== revision)
		) {
			throw new Error("Wrong revision");
		}
		return resolved.value;
	}
	async read(work: string, revision: string | null, request: unknown) {
		const { audience } = this.binding;
		const resolved = await this.resolve(work, revision);
		const asked = query.parse(request);
		const data = await this.call("read", { pin: resolved, query: asked, audience }, read);
		if (!equal(data.receipt.pin, resolved) || !equal(data.receipt.query, asked)) {
			throw new Error("Unrelated evidence");
		}
		return data;
	}
}
