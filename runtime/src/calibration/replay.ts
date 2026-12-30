import { z } from "zod";
import type { Read, Target } from "#src/contract/review.ts";
import { WorkflowError } from "../channel.ts";
import { equal, type Start } from "../schema.ts";
import { ownerKey, policy, sha, type Host } from "../transport.ts";

const packet = z.strictObject({
	kind: z.literal("agent"),
	path: z.array(z.string()),
	role: z.string(),
	prompt: z.string(),
	input: z.unknown(),
	output: z.unknown(),
	round: z.number(),
	tools: z.boolean(),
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

export function samePath(path: string[], original: string[], ids: string[]) {
	return (
		path.length === original.length &&
		path.every(
			(part, i) =>
				part === original[i] || (ids.includes(part) && z.uuid().safeParse(original[i]).success),
		)
	);
}

export async function replay(host: Host, a: Start) {
	if (a.mode !== "trial" || !("originalOutput" in a.trial)) return;
	const { sourceRun, originalOutput: ref, path } = a.trial;
	const binding = { ...host.binding, run: sourceRun };
	const source = host.env.RUN.getByName(await ownerKey(binding));
	const raw = await host.step.do("trial-input", policy, async () => {
		const result = z
			.strictObject({ ok: z.literal(true), value: z.string() })
			.parse(await source.inspect(binding, ref.id, ref.digest));
		return result.value;
	});
	if ((await sha(raw)) !== ref.digest) throw new WorkflowError("UNAVAILABLE");
	const saved = packet.parse(JSON.parse(raw));
	if (JSON.stringify(saved.path) !== path || saved.round !== 1)
		throw new WorkflowError("UNAVAILABLE");
	return { saved, sourceRun, ref, mode: a.trial.mode, used: false };
}

export function requireInput(saved: z.infer<typeof packet>, input: unknown) {
	if (saved.tools || !equal(saved.input, input)) throw new WorkflowError("UNAVAILABLE");
}
