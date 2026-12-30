import type { Workflow, Read, Answer, Meta, Page, Quote } from "@hephaestus/workflow";

export const meta = {
	name: "Record the outcome of a closed issue",
	inputs: ["record", "discussion", "targets"],
	roles: {
		reader: { kind: "language", required: true },
		judge: { kind: "decision", required: true },
	},
} satisfies Meta;
export default (async (kit) => {
	const scopes = ["record", "discussion"] as const;
	const evidence: Read[] = [];
	const missing: Read["receipt"]["omitted"][number][] = [];
	for (const scope of scopes) {
		if (scope === "discussion" && stateOf(evidence[0]?.pages[0]) !== "CLOSED") {
			break;
		}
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

	const record = evidence[0]?.pages[0];
	const state = stateOf(record);
	if (!record || state !== "CLOSED") {
		return kit.each("status", kit.targets, async (): Promise<Answer> => {
			const [first, ...rest] = missing;
			if (first) {
				return { kind: "partial", missing: [first, ...rest] };
			}
			if (!record || state === undefined) {
				return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
			}
			const summary =
				state === "OPEN"
					? "The issue is open."
					: "The issue record does not say whether the issue is closed.";
			const claim = { kind: "observed", statement: summary, quotes: [cite(record)] } as const;
			if (state === "OPEN") {
				return {
					kind: "result",
					judgment: { outcome: "DOES_NOT_APPLY", summary, evidence: [claim] },
				};
			}
			return {
				kind: "result",
				judgment: {
					outcome: "COULD_NOT_DETERMINE",
					summary,
					evidence: [claim],
					question: "Was the issue closed?",
					settledBy: "The issue state at the time of review.",
				},
			};
		});
	}

	const parts = evidence.flatMap(({ pages, receipt }) =>
		pages.map((page) => ({ id: page.id, page, receipt })),
	);
	const focus: Quote[] = [];
	if (missing.length === 0 && parts.length > 1) {
		const excerpts = await kit.parallel("parts", parts, async (part) =>
			kit.agent(
				"excerpt",
				"Quote each requested outcome, tick, confirmation, deferral and change of disposition. Keep authors and dates. Decide nothing.",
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
	const authored = (q: Quote) =>
		parts.some(
			({ page, receipt }) =>
				(receipt.scope === "discussion" || page.path === "item/description.md") && matches(page, q),
		);
	return kit.each("targets", kit.targets, async (target): Promise<Answer> => {
		const [first, ...rest] = missing;
		if (first) {
			return { kind: "partial", missing: [first, ...rest] };
		}

		return kit.agent(
			"judge",
			"For MET, quote the tick or confirmation in the issue description or discussion. Check surrounding and later passages for changes of disposition.",
			{
				target,
				evidence,
				focus,
				schema: kit.answer,
				role: "judge",
				label: meta.name,
				tools: { allow: ["range", "search", "source"], maxCalls: 8, maxInputTokens: 1_500_000 },
				check: (answer) => {
					if (answer.kind !== "result") {
						return "Give a judgment for this practice.";
					}
					const j = answer.judgment;

					if (j.outcome === "MET" && !j.evidence.some((claim) => claim.quotes.some(authored))) {
						return "Quote the authored record of the outcome in the body or discussion.";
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
function cite({ source, revision, from, to, text }: Page): Quote {
	return { source, revision, from, to, quote: text };
}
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
function stateOf(record?: Page) {
	const state = parse(record?.text ?? "")?.state;
	return typeof state === "string" ? state : undefined;
}
