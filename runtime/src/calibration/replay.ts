import { z } from "zod";
import { WorkflowError } from "#src/channel.ts";
import type { Read, Target } from "#src/contract/review.ts";
import { equal, query, type Start } from "#src/schema.ts";
import { sha, type Host } from "#src/transport.ts";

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
});
const original = z.strictObject({
	state: z.literal("available"),
	value: z.strictObject({ text: z.string().min(1), cursor: z.string().optional() }),
});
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

export async function replay(host: Host, a: Start) {
	if (a.mode !== "trial" || !("originalOutput" in a.trial)) {
		return;
	}
	const { sourceRun, originalOutput: ref, path } = a.trial;
	let raw = "";
	let cursor: string | undefined;
	do {
		const page = await host.java(
			"context",
			`${ref.id}/${cursor ?? ""}`,
			{ owner: host.owner, op: "step", id: ref.id, cursor },
			original,
		);
		raw += page.value.text;
		({ cursor } = page.value);
	} while (cursor !== undefined);
	if ((await sha(raw)) !== ref.digest) {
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
