import type {
	Workflow,
	Read,
	Answer,
	Meta,
	Page,
	Quote,
	Claim,
	Finding,
	Branch,
} from "@hephaestus/workflow";

export const meta = {
	name: "Preview each new view",
	inputs: ["record", "change", "targets"],
	roles: {
		reader: { kind: "language", required: true },
		judge: { kind: "decision", required: true },
	},
} satisfies Meta;
export default (async (kit) => {
	const scopes = ["record", "change"] as const;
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

	const parts = evidence
		.filter((r) => r.receipt.scope === "change")
		.flatMap(({ receipt, pages }) => pages.map((page) => ({ id: page.id, page, receipt })));
	const record = evidence[0]?.pages[0];

	const files = parts.filter(({ page }) => page.path.endsWith(".swift"));
	const schema = {
		jsonSchema: {
			type: "array",
			items: {
				type: "object",
				properties: { name: { type: "string", minLength: 1 }, quotes: kit.quotes.jsonSchema },
				required: ["name", "quotes"],
				additionalProperties: false,
			},
		},
		parse(value: unknown) {
			if (!Array.isArray(value)) {
				throw new Error("INVALID_ANSWER");
			}
			return value.map((item: unknown) => {
				if (!object(item) || typeof item.name !== "string" || !item.name.trim()) {
					throw new Error("INVALID_ANSWER");
				}
				const place = kit.quotes.parse(item.quotes)[0];
				if (!place) {
					throw new Error("BAD_QUOTE");
				}
				return { name: item.name, place };
			});
		},
	};
	const discovered = await kit.parallel("files", missing.length === 0 ? files : [], async (part) =>
		kit.agent(
			"find",
			"Find each new SwiftUI view type. Quote its added declaration, including declarations split across lines. Distinguish new types from edits. Include all authors. Decide nothing about previews.",
			{
				role: "reader",
				label: "Find new views",
				schema,
				evidence: [{ receipt: part.receipt, pages: [part.page] }],
				tools: false,
				check: (views) =>
					views.every((view) => supported(part.page, view.place))
						? undefined
						: "Quote the declaration from this file.",
			},
		),
	);
	const views = new Map<string, { name: string; place: Quote }>();
	const failures: Branch<Answer>[] = [];
	for (const found of discovered) {
		if (!found.ok) {
			failures.push(found);
			continue;
		}
		for (const view of found.value) {
			const { source, from } = view.place;
			views.set(JSON.stringify([source, from, view.name]), view);
		}
	}
	return kit.each("targets", kit.targets, async (target): Promise<Answer> => {
		const [first, ...rest] = missing;
		if (first) {
			return { kind: "partial", missing: [first, ...rest] };
		}

		if (!record) {
			return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
		}
		const checks = await kit.parallel(
			"views",
			[...views.values()].map((view, index) => ({ id: String(index), ...view })),
			async (view) =>
				kit.agent(
					"judge",
					`For a personal result, assess only this person's work. Use other views as context. Trace the view to its preview. Check sample data and hosts. Search for uses of the view and its hosts. View name: ${JSON.stringify(
						view.name,
					)}`,
					{
						role: "judge",
						label: "Trace previews to views",
						target,
						schema: kit.answer,
						evidence: evidence.filter((r) => r.receipt.scope === "change"),
						focus: [view.place],
						tools: {},
					},
				),
		);
		const results = [...checks, ...failures];

		const summary = "No new SwiftUI presentation applies to this review.";
		return combine(results, {
			kind: "check",
			judgment: {
				outcome: "DOES_NOT_APPLY",
				summary,
				evidence: [{ kind: "observed", statement: summary, quotes: [cite(record)] }],
			},
		});
	});
}) satisfies Workflow;
function cite({ source, revision, from, to, text }: Page): Quote {
	return { source, revision, from, to, quote: text };
}
function matches(page: Page, quote: Quote) {
	return (
		page.source === quote.source &&
		page.revision === quote.revision &&
		page.from <= quote.from &&
		page.to >= quote.to
	);
}

function supported(page: Page, place: Quote) {
	return (
		matches(page, place) &&
		page.text
			.split(/\r?\n/u)
			.slice(place.from - page.from, place.to - page.from + 1)
			.join("\n")
			.includes(place.quote)
	);
}
function object(value: unknown): value is Record<string, unknown> {
	return value !== null && typeof value === "object" && !Array.isArray(value);
}
function combine(results: readonly Branch<Answer>[], fallback: Answer): Answer {
	const gaps: Read["receipt"]["omitted"][number][] = [];
	const claims: Claim[] = [];
	const findings: Finding[] = [];
	let uncertain: Answer | undefined;
	// A statement can be longer than a summary.
	let met: string | undefined;
	for (const result of results) {
		if (!result.ok) {
			gaps.push({ reason: result.reason });
			continue;
		}
		const answer = result.value;
		if (answer.kind === "partial") {
			gaps.push(...answer.missing);
		} else if (answer.kind === "unchecked") {
			gaps.push({ reason: answer.reason });
		} else if (answer.kind === "checked") {
			gaps.push({ reason: "INVALID_ANSWER" });
		} else if (answer.judgment.outcome === "NOT_MET") {
			findings.push(...answer.judgment.findings);
		} else if (answer.judgment.outcome === "COULD_NOT_DETERMINE") {
			uncertain ??= answer;
		} else if (answer.judgment.outcome === "MET") {
			claims.push(...answer.judgment.evidence);
			met ??= answer.judgment.summary;
		}
	}
	const [first, ...rest] = findings;
	if (first) {
		return {
			kind: "check",
			judgment: { outcome: "NOT_MET", summary: first.statement, findings: [first, ...rest] },
		};
	}
	const [gap, ...other] = gaps;
	if (gap) {
		return { kind: "partial", missing: [gap, ...other] };
	}
	if (uncertain) {
		return uncertain;
	}
	const [claim, ...others] = claims;
	return claim && met !== undefined
		? {
				kind: "check",
				judgment: { outcome: "MET", summary: met, evidence: [claim, ...others] },
			}
		: fallback;
}
