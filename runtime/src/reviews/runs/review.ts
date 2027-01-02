import { z } from "zod";
import { readNames } from "#src/context/queries/reads.ts";
import {
	earlierStep,
	inputOf,
	replay,
	requireInput,
	samePath,
} from "#src/evaluation/runs/calibration/replay.ts";
import { execute, WorkflowError, code } from "#src/platform/runtime/channel.ts";
import type { ImageInput } from "#src/platform/runtime/images.ts";
import { imageBudget, model } from "#src/platform/runtime/models.ts";
import {
	answers,
	id,
	query,
	pinnedRead,
	reason,
	reported,
	version,
	quote,
	equal,
	checkStep,
	conclusion,
	subjectType,
	type CriteriaStart,
	type ReviewStart,
} from "#src/platform/runtime/schema.ts";
import { type Host, imageInput, sha, policy } from "#src/platform/runtime/transport.ts";
import type { Subject } from "#src/reviews/workflows/contract/checks.ts";
import type { Progress, RunEvent } from "#src/reviews/workflows/contract/graph.ts";
import type {
	Coverage,
	Read,
	PinnedRead,
	Reason,
	Version,
	Query,
} from "#src/reviews/workflows/contract/kit.ts";
import type { Some } from "#src/reviews/workflows/contract/review.ts";
import { Checking } from "./checking.ts";
import { type CheckForm, someOf } from "./checks.ts";
import { investigate, tools, selectPages, conversation } from "./investigate.ts";
import { partsOf } from "./parts.ts";
import { wait, selector } from "./signals.ts";

const source = z.strictObject({
	state: z.literal("available"),
	value: z.strictObject({
		id,
		digest: id,
		source: z.string().min(1).max(1_048_576),
		nodes: z.array(id),
		roles: z.array(id),
	}),
});
const path = z.array(id).min(2).max(64);
const role = id.optional();
const shown = z.array(
	z.strictObject({
		receipt: id,
		pages: z.array(z.strictObject({ id, from: z.int().positive(), to: z.int().positive() })),
	}),
);
const command = z.discriminatedUnion("op", [
	z.strictObject({ op: z.enum(readNames), path, query }).refine((c) => c.op === c.query.op),
	z.strictObject({
		op: z.literal("agent"),
		path,
		role: id,
		prompt: z.string(),
		target: id.optional(),
		evidence: shown,
		focus: z.array(quote).optional(),
		schema: z.record(z.string(), z.unknown()),
		round: z.int().positive(),
		correction: z.string().optional(),
		format: z.enum(["answer", "quotes", "custom"]),
		tools: tools.optional(),
		continues: z.boolean().optional(),
	}),
	z.strictObject({
		op: z.literal("expected"),
		selected: z.boolean(),
		path,
		ids: z
			.array(id)
			.max(512)
			.refine((a) => a.length === new Set(a).size),
	}),
	z.strictObject({
		op: z.literal("group"),
		path,
		finished: z.int().nonnegative(),
		failed: z.int().nonnegative(),
	}),
	z.strictObject({ op: z.literal("subjects"), path, type: subjectType.optional() }),
	checkStep.extend({ op: z.literal("check"), path, evidence: shown }),
	z.strictObject({ op: z.literal("finding"), path, finding: conclusion }),
	z.strictObject({ op: z.literal("release"), path }),
	z.strictObject({ op: z.literal("publish"), path, branch: z.unknown() }),
	z.strictObject({ op: z.literal("begin"), path, role }),
	z.strictObject({ op: z.literal("finish"), path }),
	z.strictObject({ op: z.literal("fail"), path, reason }),
	z.strictObject({ op: z.literal("wait"), path, event: selector }),
	z.strictObject({ op: z.literal("log"), path, text: z.string() }),
	z.strictObject({ op: z.literal("child"), path, version, input: z.unknown() }),
]);
type EventBody<T> = T extends RunEvent ? Omit<T, "position" | "run"> : never;
function pathOf(body: EventBody<RunEvent>) {
	if ("progress" in body) {
		return body.progress.path;
	}
	return "path" in body ? body.path : [];
}
const span = ({ source: sourceId, revision, from, to }: Read["pages"][number]) => ({
	source: sourceId,
	revision,
	from,
	to,
});
function attemptsOf(op: string, calls: string[]) {
	return op === "agent" ? { calls } : {};
}
/** How a step ended, as the method says it. */
function endOf(c: Extract<z.infer<typeof command>, { op: "fail" | "finish" | "group" }>) {
	switch (c.op) {
		case "fail": {
			return { state: "failed", reason: c.reason } as const;
		}
		case "finish": {
			return { state: "finished" } as const;
		}
		case "group": {
			const { finished, failed } = c;
			const counts = { finished, failed, expected: finished + failed, blocked: 0, canceled: 0 };
			return { state: "finished", counts } as const;
		}
	}
}
// The isolate takes one message of this size. A larger list goes over without its texts, and the method opens what it needs.
const handover = 500_000;
function handed(subjects: readonly Subject[]) {
	const bytes = subjects.flatMap(({ pages }) => pages).reduce((n, p) => n + p.text.length, 0);
	return bytes > handover ? subjects.map((subject) => ({ ...subject, pages: [] })) : subjects;
}
/** A run that ended before its first read says so, because the server takes no result without coverage. */
const coverageOf = (entries: readonly { coverage: Coverage }[]): Some<Coverage> =>
	someOf(entries.map((e) => e.coverage)) ?? [
		{ step: "root", receipts: [], read: [], presented: [], omitted: [] },
	];

export async function runReview(host: Host, a: ReviewStart | CriteriaStart) {
	const { run, pin, review } = a;
	const targets = "targets" in a ? a.targets : [];
	const checking = "questions" in a ? questionsOf(a) : undefined;
	let replaying: Awaited<ReturnType<typeof replay>>;
	const ids = targets.map((t) => t.id);
	const entries: { scope?: string; reads: Read[]; coverage: Coverage }[] = [];
	const visible = (scope?: string) =>
		entries.filter((e) => e.scope === undefined || e.scope === scope);
	const reads = (scope?: string) => visible(scope).flatMap((e) => e.reads);
	const groups: string[][] = [];
	const closed = new Map<string, Promise<unknown>>();
	async function close(target: string, output: unknown, failure?: Reason) {
		const pending = closed.get(target);
		if (pending) {
			return pending;
		}
		const result = failure
			? { kind: "unchecked" as const, reason: failure }
			: answers([target], output, reads(target))[0];
		if (!result) {
			throw new WorkflowError("BAD_TARGET");
		}
		const common = {
			run,
			review,
			pin,
			version: a.version,
			target,
			coverage: coverageOf(visible(target)),
		};
		const deliver = async () => {
			try {
				return await host.java(
					"close",
					JSON.stringify([target]),
					{ ...common, ...result },
					reported,
				);
			} catch (error) {
				// Only an explicit refusal permits a different closure. An absent acknowledgement can mean success.
				if (
					!(error instanceof WorkflowError) ||
					error.cause !== "invalid" ||
					result.kind === "unchecked"
				) {
					throw error;
				}
				return host.java(
					"close",
					JSON.stringify([target, "rejected"]),
					{ ...common, kind: "unchecked", reason: error.reason },
					reported,
				);
			}
		};
		const sent = deliver();
		closed.set(target, sent);
		return sent;
	}
	let position = 0;
	let serial = Promise.resolve();
	const counts = new Map<string, number>();
	const recorded = new Set<string>();
	async function record(body: EventBody<RunEvent>) {
		const about = JSON.stringify([body.kind, pathOf(body)]);
		const count = (counts.get(about) ?? 0) + 1;
		counts.set(about, count);
		const name = `${about}${count}`;
		const previous = serial;
		const send = (async () => {
			await previous;
			// After a restart, parallel steps can finish in another order than before. A stored position keeps
			// the event that took it first, so an event goes on to the next position until its own is stored.
			while (!recorded.has(name)) {
				position += 1;
				const n = position;
				const stored = await host.step.do(`event-${n}`, policy, async () => ({
					name,
					event: { ...body, position: n, run },
				}));
				await host.java(
					"record",
					String(n),
					stored.event,
					z.strictObject({ position: z.literal(n) }),
				);
				recorded.add(stored.name);
			}
		})();
		serial = send;
		return send;
	}
	// This invocation has a single owner, audience and pin. The validated query includes its cursor.
	// Share the pending read, but record coverage separately for each caller.
	const pages = new Map<string, Promise<PinnedRead>>();
	const images = new Map<string, ImageInput>();
	// Known before any prompt has an image: the first open that returns one asks for it.
	let imageTokens: number | undefined;
	const startConversation = () =>
		conversation(images, (inputs) => imageBudget(inputs, imageTokens));
	async function readPage(key: string, q: Query) {
		const { op, ...input } = q;
		const body = { owner: host.owner, pin, cause: a.cause, input };
		const r = await host.java(op, key, body, pinnedRead(op));
		if (!equal(r.receipt.pin, pin) || !equal(r.receipt.query, q)) {
			throw new WorkflowError("UNAVAILABLE");
		}
		if (op === "open" && r.result.state === "opened" && r.result.image) {
			const binding = { ...host.binding, owner: `run:${host.binding.run}` };
			if (images.size === 0) {
				({ imageTokens } = await host.java(
					"imageTokens",
					key,
					{ owner: host.owner },
					z.strictObject({ imageTokens: z.int().positive().optional() }),
				));
			}
			images.set(
				r.receipt.id,
				imageInput(host.env, binding, r.result.image, await sha(JSON.stringify([op, key])), body),
			);
		}
		return r;
	}
	async function collect(where: string[], q: Query, scope?: string, investigation?: Read[]) {
		const key = JSON.stringify(q);
		let pending = pages.get(key);
		if (!pending) {
			pending = readPage(key, q);
			pages.set(key, pending);
		}
		const r = await pending;
		if (investigation) {
			investigation.push(r);
			return r;
		}
		entries.push({
			scope,
			reads: [r],
			coverage: {
				step: `kit:${JSON.stringify(where)}`,
				receipts: [r.receipt],
				read: r.pages.map(span),
				presented: r.pages.map(span),
				omitted: r.receipt.omitted,
			},
		});
		return r;
	}
	async function load(v: Version) {
		const { value } = await host.java(
			"context",
			v.id,
			{ owner: host.owner, id: v.id, op: "workflow" },
			source,
		);
		if (value.id !== v.id || value.digest !== v.digest || (await sha(value.source)) !== v.digest) {
			throw new WorkflowError("UNAVAILABLE");
		}
		return value;
	}
	const progress = async (p: Progress) => record({ kind: "progress", progress: p });
	// The steps of the earlier run that this run read.
	const remembered = new Set<string>();
	// Java keeps the text beside the pinned evidence, with the same readers, expiry and erasure.
	async function keep(where: string[], text: string) {
		const detail = { id: await sha(JSON.stringify(where)), digest: await sha(text) };
		const parts = partsOf(text);
		// Words of an earlier text can reach each later step, so Java keeps this text for the same people. The
		// list is stored first: after a restart, parallel steps can read the earlier texts in another order.
		const continued = targets.some((t) => t.earlier)
			? await host.step.do(`continued-${detail.id}`, policy, async () => [...remembered].toSorted())
			: [];
		for (const [index, part] of parts.entries()) {
			await host.java(
				"detail",
				`${detail.id}/${index + 1}`,
				{
					owner: host.owner,
					...detail,
					part: index + 1,
					parts: parts.length,
					text: part,
					...(continued.length > 0 ? { continued } : {}),
				},
				z.strictObject({ id: z.literal(detail.id), digest: z.literal(detail.digest) }),
			);
		}
		return detail;
	}
	async function detailOf(
		where: string[],
		packet: object,
		session?: ReturnType<typeof conversation>,
	) {
		const rejections = session && session.rejections.length > 0 ? session.rejections : undefined;
		return keep(where, JSON.stringify({ ...packet, rejections, turns: session?.turns }));
	}
	// A refused detail must not replace the reason that ended the step.
	async function detailOfFailure(...args: Parameters<typeof detailOf>) {
		try {
			return await detailOf(...args);
		} catch (error) {
			if (error instanceof WorkflowError) {
				return;
			}
			throw error;
		}
	}
	const sessions = new Map<string, ReturnType<typeof conversation>>();
	type Agent = Extract<z.infer<typeof command>, { op: "agent" }>;
	async function reuse(
		c: Agent,
		where: string[],
		target: ReviewStart["targets"][number] | undefined,
		selected: Read[],
	) {
		const prior = replaying;
		if (!prior) {
			return;
		}
		if (!samePath(where, prior.saved, target)) {
			if (prior.mode === "step") {
				throw new WorkflowError("INCOMPLETE");
			}
			return;
		}
		if (prior.used || c.round !== 1) {
			return;
		}
		const owner = target?.id;
		prior.used = true;
		if (prior.mode !== "from") {
			const material = [...selected];
			for (const [index, q] of prior.saved.tools.entries()) {
				if (c.tools === false || (c.tools?.allow && !c.tools.allow.includes(q.op))) {
					throw new WorkflowError("UNAVAILABLE");
				}
				material.push(await collect([...where, "recheck", String(index)], q, owner));
			}
			requireInput(prior.saved, inputOf(target, material, c.focus));
		}

		if (prior.mode !== "fault") {
			return;
		}
		if (c.role !== prior.saved.role) {
			throw new WorkflowError("UNAVAILABLE");
		}
		sessions.set(JSON.stringify(where), startConversation());
		return prior;
	}
	// What the same step read and concluded in the earlier run is data for the model. The prompt
	// of the workflow says what to do with it.
	const memories = new Map<string, string | undefined>();
	async function remember(key: string, where: string[], target?: ReviewStart["targets"][number]) {
		const earlier = target?.earlier;
		if (!earlier || memories.has(key)) {
			return memories.get(key);
		}
		const found = await earlierStep(
			host,
			where.map((part) => (part === target.id ? earlier.target : part)),
		);
		for (const step of found?.steps ?? []) {
			remembered.add(step);
		}
		const memory = found
			? `# Your earlier look at revision ${earlier.revision} (data)\nReads then: ${JSON.stringify(found.last.tools)}\nAnswer then: ${JSON.stringify(found.last.output)}`
			: undefined;
		memories.set(key, memory);
		return memory;
	}
	async function agent(c: Agent, where: string[], calls: string[], scope?: string, child?: string) {
		const target = targets.find((t) => t.id === (c.target ?? scope));
		if (c.target !== undefined && (!target || (scope !== undefined && scope !== c.target))) {
			throw new WorkflowError("BAD_TARGET");
		}
		const owner = target?.id;
		const evidence = c.evidence.map((selection) => selectPages(reads(owner), selection));
		const prior = await reuse(c, where, target, evidence);
		if (prior) {
			return { prior };
		}
		const group = [...where, String(c.round)];
		const key = JSON.stringify(where);
		const session = sessions.get(key) ?? startConversation();
		if (c.round > 1 && !sessions.has(key)) {
			throw new WorkflowError("WORKFLOW_FAILED");
		}
		sessions.delete(key);
		session.turns = [];
		const collected: Read[] = [];
		const memory = c.continues === true ? await remember(key, where, target) : undefined;
		try {
			const decision = await investigate(
				memory === undefined ? c : { ...c, prompt: `${c.prompt}\n\n${memory}` },
				evidence,
				async (q, i) => collect([...group, "read", String(i)], q, owner, collected),
				async (messages, i, tool) =>
					model(
						host,
						[...group, "model", String(i)],
						c.role,
						messages,
						child,
						(call) => {
							calls.push(call);
						},
						tool,
						[...session.visible.values()],
					),
				target,
				session,
			);
			sessions.set(key, session);
			const material = session.reads;
			const detail = await detailOf(
				["agent", ...group],
				{
					kind: "agent",
					path: where,
					role: c.role,
					prompt: c.prompt,
					target: owner,
					input: inputOf(target, material, c.focus),
					output: decision.value,
					continued: memory === undefined ? undefined : target?.earlier?.run,
					round: c.round,
					tools: material.slice(evidence.length).map((r) => r.receipt.query),
				},
				session,
			);
			return { value: decision.value, detail };
		} catch (error) {
			const { failure } = session;
			if (session.turns.length === 0) {
				throw error;
			}
			const detail = await detailOfFailure(
				["agent", ...group],
				{
					kind: "agent",
					path: where,
					role: c.role,
					target: owner,
					input: inputOf(target, session.reads, c.focus),
					failure,
				},
				session,
			);
			return { error, detail };
		} finally {
			const material = session.reads;
			entries.push({
				scope: owner,
				reads: collected.map((r) => ({
					...r,
					pages: r.pages.filter((p) => session.presented.has(JSON.stringify(span(p)))),
				})),
				coverage: {
					step: `agent:${JSON.stringify(group)}`,
					receipts: material.map((r) => r.receipt),
					read: material.flatMap((r) => r.pages.map(span)),
					presented: [...session.presented.values()],
					observations: [...session.observations],
					omitted: material.flatMap((r) => r.receipt.omitted),
				},
			});
		}
	}
	function questionsOf({ questions }: CriteriaStart) {
		return new Checking(
			{
				...questions,
				item: pin.work,
				revision: pin.revision,
				...(a.question === undefined ? {} : { question: a.question.words }),
			},
			{
				// A receipt is compared with its query as text, so both need the order of the schema.
				read: async (q, where) => collect(where, query.parse(q)),
				receipts: () => entries.flatMap((e) => e.coverage.receipts),
				ask,
			},
		);
	}
	/** One conversation about the questions of a check step, with the same record as an agent step. */
	async function ask(
		where: string[],
		request: { role: string; form: CheckForm; shown: readonly Read[]; tools?: false },
	) {
		const { form } = request;
		const session = startConversation();
		const collected: Read[] = [];
		const calls: string[] = [];
		const packet = { kind: "check", path: where, role: request.role, prompt: form.content };
		try {
			const { value } = await investigate(
				{
					prompt: form.content,
					schema: form.parameters,
					format: "custom",
					form,
					...(request.tools === undefined ? {} : { tools: request.tools }),
				},
				[...request.shown],
				async (q, i) => collect([...where, "read", String(i)], q, undefined, collected),
				async (messages, i, tool) =>
					model(
						host,
						[...where, "model", String(i)],
						request.role,
						messages,
						undefined,
						(call) => {
							calls.push(call);
						},
						tool,
						[...session.visible.values()],
					),
				undefined,
				session,
			);
			if (!form.made(value)) {
				throw new WorkflowError("INVALID_ANSWER");
			}
			const detail = await detailOf(["check", ...where], { ...packet, output: value }, session);
			return { said: value, detail, calls, call: calls.at(-1) };
		} catch (error) {
			if (session.turns.length > 0) {
				const { failure } = session;
				await detailOfFailure(["check", ...where], { ...packet, failure }, session);
			}
			throw error;
		} finally {
			const material = session.reads;
			entries.push({
				reads: collected,
				coverage: {
					step: `check:${JSON.stringify(where)}`,
					receipts: material.map((r) => r.receipt),
					read: material.flatMap((r) => r.pages.map(span)),
					presented: [...session.presented.values()],
					omitted: material.flatMap((r) => r.receipt.omitted),
				},
			});
		}
	}
	/** The steps that need neither a model nor another Workflow. */
	async function plain(
		c: z.infer<typeof command>,
		at: { where: string[]; scope: string | undefined; since: string },
		waiting: Parameters<typeof wait>[5],
	): Promise<{ value?: unknown; detail?: Awaited<ReturnType<typeof keep>> }> {
		const { where } = at;
		if (c.op === "log") {
			return { detail: await keep(where, c.text) };
		}
		if (c.op === "wait") {
			return { value: await wait(host, where, a.cause.id, at.since, c.event, waiting) };
		}
		if ("query" in c) {
			const output = await collect(where, c.query, at.scope);
			const read = { kind: "read", input: c.query, output };
			return { value: output, detail: await detailOf(["read", ...where], read) };
		}
		return {};
	}
	function declared(wanted: Version) {
		if (!a.dependencies.some((d) => equal(d, wanted))) {
			throw new WorkflowError("UNAVAILABLE");
		}
		return wanted;
	}
	/** What a method asks about the criteria of its version. */
	async function examine(
		own: Checking,
		c: Extract<z.infer<typeof command>, { op: "subjects" | "finding" | "check" }>,
		at: { node: string; where: string[] },
		counted: Parameters<Checking["check"]>[1],
	) {
		switch (c.op) {
			case "subjects": {
				const { subjects } = await own.subjects(c.type, at.where);
				return handed(subjects);
			}
			case "finding": {
				own.conclude(c.finding);
				return;
			}
			case "check": {
				const evidence = c.evidence.map((selection) => selectPages(reads(), selection));
				return own.check({ ...c, ...at, evidence }, counted);
			}
		}
	}
	function resolveScope(c: z.infer<typeof command>, where: string[], prefix: string[]) {
		const group = groups.find(
			(g) => where.length > g.length && g.every((part, i) => part === where[i]),
		);
		const scope = group && where[group.length];
		if (group && (scope === undefined || !ids.includes(scope))) {
			throw new WorkflowError("BAD_TARGET");
		}
		if (
			c.op === "publish" &&
			(prefix.length > 0 || group === undefined || where.length !== group.length + 1)
		) {
			throw new WorkflowError("BAD_TARGET");
		}
		if (c.op === "expected" && c.selected) {
			if (prefix.length > 0 || scope !== undefined || !equal(ids, c.ids)) {
				throw new WorkflowError("BAD_TARGET");
			}
			groups.push(where);
		}
		return scope;
	}
	function authorize(c: z.infer<typeof command>, pkg: z.infer<typeof source>["value"]) {
		const node = c.path.at(-2);
		if (node === undefined || !pkg.nodes.includes(node)) {
			throw new WorkflowError("WORKFLOW_FAILED");
		}
		if ("role" in c && c.role !== undefined && !pkg.roles.includes(c.role)) {
			throw new WorkflowError("MODEL_UNBOUND");
		}
		return node;
	}
	const packages = new Map<string, z.infer<typeof source>["value"]>();
	async function invoke(
		v: Version,
		prefix: string[],
		level: number,
		input?: unknown,
	): Promise<unknown> {
		const pkg = packages.get(v.id);
		const child = prefix.length > 0 ? v.id : undefined;
		if (!pkg || prefix.length > 48) {
			throw new WorkflowError("RESOURCE_LIMIT");
		}
		return execute(
			host.env.EXECUTOR,
			level,
			pkg.source,
			{
				pin,
				targets,
				...("questions" in a ? { questions: a.questions } : {}),
				cause: a.cause,
				question: a.question,
				input,
				root: prefix.length === 0,
			},
			async (raw) => {
				await host.active();
				const c = command.parse(raw);
				const where = [...prefix, ...c.path];
				const scope = resolveScope(c, where, prefix);
				if (c.op === "publish") {
					if (scope === undefined) {
						throw new WorkflowError("BAD_TARGET");
					}
					await close(scope, [c.branch]);
					return;
				}
				const node = authorize(c, pkg);
				if (c.op === "release") {
					sessions.delete(JSON.stringify(where));
					return;
				}
				const base = {
					operation: c.op,
					childRun:
						c.op === "child" ? await sha(JSON.stringify([run, where, c.version])) : undefined,
					path: where,
					node,
					attempt: c.op === "agent" ? c.round : 1,
					at: new Date().toISOString(),
				};

				if (c.op === "fail" || c.op === "finish" || c.op === "group") {
					return progress({ ...base, ...endOf(c) });
				}
				if (c.op === "expected") {
					await record({ kind: "expected", path: where, ids: c.ids });
				}
				await progress({ ...base, state: "running" });
				if (["begin", "expected"].includes(c.op)) {
					return;
				}
				const calls: string[] = [];
				const attempts = attemptsOf(c.op, calls);
				let detail;
				try {
					let value: unknown;
					({ value, detail } = await plain(c, { where, scope, since: base.at }, async (until) =>
						progress({ ...base, state: "waiting", why: "reply", until }),
					));
					if (c.op === "agent") {
						const response = await agent(c, where, calls, scope, child);
						if ("error" in response) {
							detail = response.detail;
							throw response.error;
						}
						if (response.prior) {
							const { prior } = response;
							await progress({
								...base,
								state: "reused",
								sourceRun: prior.sourceRun,
								sourcePath: prior.saved.path,
								detail: prior.ref,
							});
							return prior.saved.output;
						}
						value = response.value;
						detail = response.detail;
					}
					if ((c.op === "subjects" || c.op === "finding" || c.op === "check") && checking) {
						value = await examine(checking, c, { node, where }, async (told) =>
							progress({
								...base,
								state: "running",
								at: new Date().toISOString(),
								counts: told,
							}),
						);
					}
					if (c.op === "child") {
						value = await invoke(declared(c.version), where, level + 1, c.input);
					}
					await progress({
						...base,
						...attempts,
						detail,
						state: "finished",
						at: new Date().toISOString(),
					});
					return value;
				} catch (error) {
					await progress({
						...base,
						...attempts,
						detail,
						state: "failed",
						reason: code(error),
						at: new Date().toISOString(),
					});
					throw error;
				}
			},
		);
	}
	let failure: Reason | undefined;
	let results: unknown;
	try {
		await host.active();
		await record({ kind: "expected", path: [], ids });
		for (const v of [a.version, ...a.dependencies]) {
			packages.set(v.id, await load(v));
		}
		replaying = "targets" in a ? await replay(host, a) : undefined;
		if (a.mode === "trial" && a.trial.mode === "probe") {
			const { source: draft, nodes, roles } = a.trial;
			packages.set(a.version.id, {
				id: a.version.id,
				digest: await sha(draft),
				source: draft,
				nodes,
				roles,
			});
		}
		results = await invoke(a.version, [], 0);
		if (replaying && !replaying.used) {
			throw new WorkflowError("UNAVAILABLE");
		}
	} catch (error) {
		failure = code(error);
	}
	await serial;
	if (checking) {
		const coverage = coverageOf(entries);
		const send = async (key: string[], result: ReturnType<Checking["result"]>) =>
			host.java(
				"result",
				JSON.stringify(key),
				{ review, run, pin, ...result, coverage },
				z.strictObject({ recorded: z.literal(true) }),
			);
		try {
			await send([run], checking.result(failure));
		} catch (error) {
			failure ??= code(error);
			// Only an explicit refusal permits a different result. An absent acknowledgement can mean success.
			if (error instanceof WorkflowError && error.cause === "invalid") {
				await send([run, "refused"], checking.nothing(error.reason));
			}
		}
	}
	for (const target of ids) {
		try {
			await close(target, results, failure);
		} catch (error) {
			failure ??= code(error);
		}
	}
	let state: "canceled" | "failed" | "finished" = failure ? "failed" : "finished";
	if (failure === "STOPPED") {
		state = "canceled";
	}
	await record({ kind: "end", state, reason: failure });
	return state;
}
