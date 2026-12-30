import type { Answer, Meta, Read, Workflow } from "@hephaestus/workflow";

export const meta = {
	name: "Default",
	inputs: ["required sources", "targets"],
	roles: {
		judge: { kind: "decision", required: true },
	},
} satisfies Meta;

export default (async (kit) =>
	kit.each("targets", kit.targets, async (target): Promise<Answer> => {
		const evidence: Read[] = [];
		const { required } = target.practice;
		const scopes = new Set(required.length === 0 ? (["record"] as const) : required);
		for (const scope of scopes) {
			let cursor: string | undefined;
			const seen = new Set<string>();
			for (;;) {
				const part = await kit.read("source", {
					op: "source",
					scope,
					...(cursor === undefined ? {} : { cursor }),
				});
				evidence.push(part);
				if (part.receipt.status === "complete") {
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
					return { kind: "partial", missing: part.receipt.omitted };
				}
				seen.add(cursor);
			}
		}
		const supplied =
			scopes.has("change") &&
			evidence.every(
				({ receipt }) =>
					receipt.status === "complete" && ["record", "change", "issues"].includes(receipt.scope),
			);
		return kit.agent(
			"judge",
			supplied
				? "Review this pull request against one practice. Decide from the supplied sources. Distinguish an attempted retry from a verified repair of the same item."
				: "Check only the practice requested for this target. Decide when it applies and what the change promises. " +
						"Read and search the original sources for evidence for and against your conclusion. " +
						"Follow the changed behavior to callers and tests. Cite the lines that support your result. " +
						"For recovery, trace the same failed item through the retry and verify its final state. " +
						"An attempted fallback or success on the next item does not establish recovery. " +
						"Check each file separately. Distinguish a concurrent edit from a failed write. " +
						"A log, saved output or coverage report alone cannot show what a user saw. " +
						"A failed read cannot establish absence. Report a gap if you cannot reach the necessary evidence.",
			{
				role: "judge",
				label: "Check the practice",
				schema: kit.answer,
				target,
				evidence,
				tools: supplied ? false : { maxCalls: 24, maxInputTokens: 1_500_000 },
			},
		);
	})) satisfies Workflow;
