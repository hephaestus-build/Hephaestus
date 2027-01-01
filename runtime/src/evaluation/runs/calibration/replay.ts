import { z } from "zod";
import { WorkflowError } from "#src/platform/runtime/channel.ts";
import type { Read, Target } from "#src/reviews/workflows/contract/review.ts";
import { equal, query, type ReviewStart } from "#src/platform/runtime/schema.ts";
import { sha, type Host } from "#src/platform/runtime/transport.ts";

const packet = z.strictObject({
	kind: z.literal("agent"),
	path: z.array(z.string()),
	role: z.string(),
	prompt: z.string(),
	input: z.unknown(),
	output: z.unknown(),
	round: z.number(),
	target: z.string().optional(),
	tools: z.array(query),
	rejections: z
		.array(
			z.strictObject({
				attempt: z.int().positive(),
				reason: z.string(),
				field: z.string().optional(),
			}),
		)
		.optional(),
	turns: z.array(z.unknown()),
	// The earlier run whose step this step continued.
	continued: z.string().optional(),
});
const original = z.union([
	z.strictObject({
		state: z.literal("available"),
		value: z.strictObject({ text: z.string().min(1), cursor: z.string().optional() }),
	}),
	z.strictObject({ state: z.enum(["expired", "deleted", "unavailable"]) }),
]);
// The complete text of a step that Java keeps. `earlier` reads a step of the run that this run continues.
async function kept(host: Host, op: "step" | "earlier", id: string) {
	let raw = "";
	let cursor: string | undefined;
	do {
		const page = await host.java(
			"context",
			`${op === "step" ? "" : "earlier/"}${id}/${cursor ?? ""}`,
			{ owner: host.owner, op, id, cursor },
			original,
		);
		if (page.state !== "available") {
			return;
		}
		raw += page.value.text;
		({ cursor } = page.value);
	} while (cursor !== undefined);
	return raw;
}
// What a step of the earlier run read and concluded. A text that is gone gives nothing, and the step starts from zero.
export async function earlierStep(host: Host, path: string[]) {
	let last: z.infer<typeof packet> | undefined;
	const steps: string[] = [];
	for (let round = 1; ; round += 1) {
		const id = await sha(JSON.stringify(["agent", ...path, String(round)]));
		const raw = await kept(host, "earlier", id);
		const saved = raw === undefined ? undefined : packet.safeParse(JSON.parse(raw)).data;
		if (!saved) {
			return last && { last, steps };
		}
		last = saved;
		steps.push(id);
	}
}
export function inputOf(target: Target | undefined, reads: Read[], focus: unknown) {
	return {
		practice: target?.practice,
		about: target?.about,
		focus: focus ?? null,
		evidence: reads.map(({ receipt, pages }) => ({
			query: receipt.query,
			pin: receipt.pin,
			status: receipt.status,
			omitted: receipt.omitted,
			pages: pages.map(({ source, revision, path, from, to, text }) => ({
				source,
				revision,
				path,
				from,
				to,
				text,
			})),
		})),
	};
}

export function samePath(path: string[], saved: z.infer<typeof packet>, target?: Target) {
	const expected = saved.path;
	if (
		saved.target !== undefined &&
		(!target ||
			!equal(
				inputOf(target, [], null).practice,
				z.object({ practice: z.unknown() }).parse(saved.input).practice,
			) ||
			!equal(target.about, z.object({ about: z.unknown() }).parse(saved.input).about))
	) {
		return false;
	}
	if (saved.target === undefined && target !== undefined) {
		return false;
	}
	return (
		path.length === expected.length &&
		path.every(
			(part, i) => part === expected[i] || (part === target?.id && expected[i] === saved.target),
		)
	);
}

export async function replay(host: Host, a: ReviewStart) {
	if (a.mode !== "trial" || !("originalOutput" in a.trial)) {
		return;
	}
	const { sourceRun, originalOutput: ref, path } = a.trial;
	const raw = await kept(host, "step", ref.id);
	if (raw === undefined || (await sha(raw)) !== ref.digest) {
		throw new WorkflowError("UNAVAILABLE");
	}
	const saved = packet.parse(JSON.parse(raw));
	if (JSON.stringify(saved.path) !== path || saved.round !== 1) {
		throw new WorkflowError("UNAVAILABLE");
	}
	return { saved, sourceRun, ref, mode: a.trial.mode, used: false };
}

export function requireInput(saved: z.infer<typeof packet>, input: unknown) {
	if (!equal(saved.input, input)) {
		throw new WorkflowError("UNAVAILABLE");
	}
}
