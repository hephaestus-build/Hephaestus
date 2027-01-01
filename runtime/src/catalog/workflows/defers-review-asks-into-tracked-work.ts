import type { Workflow, Answer, Read, Meta } from "@hephaestus/workflow";

export const meta = {
	name: "Track deferred review requests",
	inputs: ["record", "discussion", "decisions", "issues", "change", "targets"],
	roles: { judge: { kind: "language", required: true } },
} satisfies Meta;

export default (async (kit) => {
	const scopes = ["record", "discussion", "decisions", "issues", "change"] as const;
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

		return kit.agent(
			"judge",
			"Trace each substantive request through the discussion and the change. Check each deferred request for a tracked follow-up or a waiver. Read the linked issue records to verify what the follow-up covers.",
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
