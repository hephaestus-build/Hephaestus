import type { Workflow, Answer, Read, Meta } from "@hephaestus/workflow";

export const meta = {
	name: "Respond to each review comment",
	inputs: ["record", "discussion", "decisions", "commits", "targets"],
	roles: { judge: { kind: "language", required: true } },
} satisfies Meta;

export default (async (kit) => {
	const { targets, each, answer } = kit;
	const scopes = ["record", "discussion", "decisions", "commits"] as const;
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
			// An oversized match can be omitted even when a later page is available.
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
	return each("targets", targets, async (target): Promise<Answer> => {
		const [first, ...rest] = missing;
		if (first) {
			return { kind: "partial", missing: [first, ...rest] };
		}

		return kit.agent(
			"judge",
			"Identify each substantive reviewer request. Trace replies, thread resolution and later commits. Use comment and commit dates to check the order. Treat requests after the merge or close separately. Read the changed lines before you credit a commit.",
			{
				label: "Match requests to responses",
				role: "judge",
				target,
				schema: answer,
				evidence,
				tools: { allow: ["open", "search", "follow"] },
			},
		);
	});
}) satisfies Workflow;
