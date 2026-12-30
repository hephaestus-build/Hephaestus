import type { Answer, Meta, Quote, Read, Workflow } from "@hephaestus/workflow";

export const meta = {
	name: "Default",
	inputs: ["required sources", "targets"],
	roles: {
		reader: { kind: "language", required: false },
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
		const parts = evidence.flatMap(({ pages, receipt }) =>
			pages.map((page) => ({ id: page.id, page, receipt })),
		);
		const focus: Quote[] = [];
		if (parts.length > 1) {
			const notes = await kit.parallel("parts", parts, async (part) =>
				kit.agent(
					"note",
					"Quote each place that helps decide this practice, for or against. Keep the original text. Decide nothing.",
					{
						role: "reader",
						label: "Read one part",
						schema: kit.quotes,
						target,
						evidence: [{ pages: [part.page], receipt: part.receipt }],
						check: (quotes) =>
							quotes.some(
								(place) =>
									place.source !== part.page.source ||
									place.revision !== part.page.revision ||
									place.from < part.page.from ||
									place.to > part.page.to,
							)
								? "Quote only lines in the part you just read. Use its source and revision."
								: undefined,
						tools: false,
					},
				),
			);
			const missing: Read["receipt"]["omitted"][number][] = [];
			for (const note of notes) {
				if (note.ok) {
					focus.push(...note.value);
				} else {
					missing.push({ source: note.id, reason: note.reason });
				}
			}
			const [first, ...rest] = missing;
			if (first) {
				return { kind: "partial", missing: [first, ...rest] };
			}
		}
		return kit.agent(
			"judge",
			"Check the practice for this target. Read the original passages for and against the conclusion. " +
				"Follow changed behavior to callers and tests. Look for a case that disproves the conclusion. " +
				"For recovery, trace the same failed item through the retry and check its final state. " +
				"An attempted fallback or success on the next item does not establish recovery. " +
				"Empty notes and failed reads do not prove absence. Report a gap if you cannot reach the necessary evidence.",
			{
				role: "judge",
				label: "Check the practice",
				schema: kit.answer,
				target,
				evidence,
				...(focus.length > 0 ? { focus } : {}),
				tools: { maxCalls: 24, maxInputTokens: 128_000 },
			},
		);
	})) satisfies Workflow;
