import type { Workflow, Read, Answer, Meta, Page, Quote } from "@hephaestus/workflow";

export const meta = {
	name: "Ask questions a teammate can answer",
	inputs: ["messages", "targets"],
	roles: {
		reader: { kind: "language", required: true },
		judge: { kind: "decision", required: true },
	},
} satisfies Meta;
export default (async (kit) => {
	const scopes = ["messages"] as const;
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
			if (part.receipt.status === "complete") {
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
	const versions = new Map<string, string>();
	for (const { page } of parts) {
		const { byline, path } = page;
		if (
			!byline ||
			!byline.version ||
			!Number.isFinite(Date.parse(byline.time)) ||
			(versions.has(path) && versions.get(path) !== byline.version)
		) {
			missing.push({ reason: "INCOMPLETE" });
			break;
		}
		versions.set(path, byline.version);
	}
	const focus: Quote[] = [];
	if (missing.length === 0 && parts.length > 1) {
		const excerpts = await kit.parallel("parts", parts, async (part) =>
			kit.agent(
				"excerpt",
				"Quote each question, its context and requests for clarification in turn order. Keep the message paths.",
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

		const person = target.about.kind === "account" ? target.about.id : undefined;
		const turns = parts.flatMap(({ page }, index) =>
			page.byline?.accountId === person && page.text.trim().length > 0
				? [{ page, number: index + 1 }]
				: [],
		);
		if (person === undefined || turns.length === 0) {
			return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
		}
		const own = (q: Quote) => turns.some(({ page }) => matches(page, q));
		return kit.agent(
			"judge",
			`Count messages from 1 across all pages. This person wrote messages ${turns.map((turn) => turn.number).join(", ")}. Use each message's time and version to read the conversation in order. Check earlier context before you say it is missing. Quote this person's question first and use their own turn for an example. Other turns can supply context.`,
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

					if (j.outcome === "MET" && j.example && !own(j.example)) {
						return "Use this person's turn for the example or omit it.";
					}
					if (
						(j.outcome === "MET" && !own(j.evidence[0].quotes[0])) ||
						(j.outcome === "NOT_MET" && j.findings.some((problem) => !own(problem.quotes[0])))
					) {
						return "Quote this person's question first.";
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
