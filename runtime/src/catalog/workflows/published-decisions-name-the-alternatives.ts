import type { Workflow, Read, Answer, Meta, Page, Quote } from "@hephaestus/workflow";

export const meta = {
	name: "Say what else you considered",
	inputs: ["document", "targets"],
	roles: {
		reader: { kind: "language", required: true },
		judge: { kind: "decision", required: true },
	},
} satisfies Meta;
export default (async (kit) => {
	const scopes = ["document"] as const;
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

	const parts = evidence.flatMap(({ pages, receipt }) =>
		pages.map((page) => ({ id: page.id, page, receipt })),
	);
	const focus: Quote[] = [];
	if (missing.length === 0 && parts.length > 1) {
		const excerpts = await kit.parallel("parts", parts, async (part) =>
			kit.agent(
				"excerpt",
				"Quote the purpose, decision, options, constraints and reasons. Include reasons apart from their options. Decide nothing.",
				{
					role: "reader",
					label: "Read one part",
					schema: kit.quotes,
					tools: false,
					evidence: [{ pages: [part.page], receipt: part.receipt }],
					check: (quotes) =>
						quotes.every((place) => matches(part.page, place))
							? undefined
							: "Quote only this part.",
				},
			),
		);
		for (const part of excerpts) {
			if (part.ok) {
				focus.push(...part.value);
			} else {
				missing.push({ reason: part.reason, source: part.id });
			}
		}
	}
	return kit.each("targets", kit.targets, async (target): Promise<Answer> => {
		const [first, ...rest] = missing;
		if (first) {
			return { kind: "partial", missing: [first, ...rest] };
		}

		const pages = parts.filter(({ page }) => page.path === "item/document.md");
		if (pages.length === 0 || (parts.length > 1 && focus.length === 0)) {
			return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
		}
		const body = (q: Quote) => pages.some(({ page }) => matches(page, q));
		return kit.agent(
			"judge",
			"Match each reason to its option across sections. Cite the body for the decision, options and reasons.",
			{
				target,
				evidence,
				focus,
				schema: kit.answer,
				role: "judge",
				label: meta.name,
				tools: { allow: ["open", "search", "follow"] },
				check: (answer) => {
					if (answer.kind !== "check") {
						return "Give a judgment for this practice.";
					}
					const j = answer.judgment;

					if (j.outcome === "MET" && !j.evidence.some((claim) => claim.quotes.some(body))) {
						return "Quote the alternative and its reason or constraint in the document body.";
					}
					if (j.outcome === "NOT_MET" && j.findings.some((problem) => !problem.quotes.some(body))) {
						return "Quote the decision in the document body for each problem.";
					}
				},
			},
		);
	});
}) satisfies Workflow;
function matches(page: Page, quote: Quote) {
	return (
		page.source === quote.source &&
		page.revision === quote.revision &&
		page.from <= quote.from &&
		page.to >= quote.to
	);
}
