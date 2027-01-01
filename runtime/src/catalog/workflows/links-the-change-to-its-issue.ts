import type { Workflow, Answer, Read, Meta } from "@hephaestus/workflow";

export const meta = {
	name: "Link the change to its issue",
	inputs: ["record", "issues", "commits", "targets"],
	roles: { judge: { kind: "language", required: true } },
} satisfies Meta;

export default (async (kit) => {
	const scopes = ["record", "issues", "commits"] as const;
	const evidence: Read[] = [];
	const missing: Read["receipt"]["omitted"][number][] = [];
	for (const scope of scopes) {
		let cursor: string | undefined;
		const seen = new Set<string>();
		for (;;) {
			const part = await kit.open({
				item: kit.pin.work,
				part: scope,
				...(cursor === undefined ? {} : { cursor }),
			});
			evidence.push(part);
			if (
				part.result.state === "opened" &&
				part.result.cursor === undefined &&
				part.result.gap === undefined &&
				part.receipt.matches === part.pages.length
			) {
				break;
			}
			cursor = part.receipt.cursor;
			if (
				part.receipt.matches > part.pages.length ||
				cursor === undefined ||
				seen.has(cursor) ||
				evidence.length >= 128
			) {
				missing.push(...part.receipt.omitted);
				break;
			}
			seen.add(cursor);
		}
	}
	return kit.each("targets", kit.targets, async (target): Promise<Answer> => {
		const [first, ...rest] = missing;
		if (first) {
			return { kind: "partial", missing: [first, ...rest] };
		}

		const pages = (scope: string) =>
			evidence.filter((r) => r.receipt.scope === scope).flatMap((r) => r.pages);
		const linked = parse(pages("issues")[0]?.text ?? "");
		const commits = pages("commits").map((p) => parse(p.text));
		if (!linked || !Array.isArray(linked.items) || commits.some((c) => !c)) {
			return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
		}

		const record = parse(pages("record")[0]?.text ?? "");
		const local = new Map<number, number>();
		for (const [index, item] of linked.items.entries()) {
			if (object(item) && item.local === true && typeof item.number === "number") {
				local.set(item.number, index);
			}
		}
		const references = [];
		for (const [source, refs, isCommit] of [
			[record, linked.references, false],
			...commits.map((c) => [c, c?.references, true] as const),
		] as const) {
			if (!source || !Array.isArray(refs)) {
				return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
			}
			for (const ref of refs) {
				const reference = resolve(source, ref, isCommit, local);
				if (!reference) {
					return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
				}
				references.push(reference);
			}
		}
		const facts = { references };
		return kit.agent(
			"judge",
			`Verify each reference against its own issue. The target is a zero-based index into items. An absent target means the reference did not match. If leftOut is true, the issue text is unavailable.` +
				`\n${JSON.stringify(facts)}`,
			{
				label: meta.name,
				role: "judge",
				target,
				schema: kit.answer,
				evidence,
				tools: { allow: ["open", "search", "follow"] },
			},
		);
	});
}) satisfies Workflow;

function object(value: unknown): value is Record<string, unknown> {
	return value !== null && typeof value === "object" && !Array.isArray(value);
}
function parse(text: string) {
	try {
		const value: unknown = JSON.parse(text);
		return object(value) ? value : undefined;
	} catch {
		return null;
	}
}
function resolve(
	source: Record<string, unknown>,
	ref: unknown,
	isCommit: boolean,
	local: Map<number, number>,
) {
	if (!object(ref) || typeof ref.local !== "boolean" || typeof ref.number !== "number") {
		return;
	}
	const field = isCommit ? "message" : ref.field;
	if (typeof field !== "string") {
		return;
	}
	const value = source[field];
	const { start, end } = ref;
	if (
		typeof value !== "string" ||
		typeof start !== "number" ||
		typeof end !== "number" ||
		!Number.isSafeInteger(start) ||
		!Number.isSafeInteger(end) ||
		start < 0 ||
		start >= end ||
		end > value.length
	) {
		return;
	}
	return {
		...ref,
		sha: source.sha,
		text: value.slice(start, end),
		target: ref.local ? local.get(ref.number) : undefined,
	};
}
