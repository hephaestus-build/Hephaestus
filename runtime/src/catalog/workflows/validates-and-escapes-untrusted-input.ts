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
	name: "Validate and escape untrusted input",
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

	const schema = {
		jsonSchema: {
			type: "array",
			items: {
				type: "object",
				required: ["statement", "severity", "quotes"],
				properties: {
					statement: { type: "string", minLength: 1 },
					severity: { enum: ["TRIVIAL", "MINOR", "MAJOR", "CRITICAL"] },
					quotes: kit.quotes.jsonSchema,
				},
				additionalProperties: false,
			},
		},
		parse(value: unknown) {
			if (!Array.isArray(value)) {
				throw new Error("INVALID_ANSWER");
			}
			return value.map((item: unknown): Finding => {
				if (!object(item) || typeof item.statement !== "string" || !item.statement.trim()) {
					throw new Error("INVALID_ANSWER");
				}
				const { severity } = item;
				if (
					severity !== "TRIVIAL" &&
					severity !== "MINOR" &&
					severity !== "MAJOR" &&
					severity !== "CRITICAL"
				) {
					throw new Error("INVALID_ANSWER");
				}
				const [first, ...rest] = kit.quotes.parse(item.quotes);
				if (!first) {
					throw new Error("BAD_QUOTE");
				}
				return { kind: "observed", statement: item.statement, severity, quotes: [first, ...rest] };
			});
		},
	};
	return kit.each("targets", kit.targets, async (target): Promise<Answer> => {
		const [first, ...rest] = missing;
		if (first) {
			return { kind: "partial", missing: [first, ...rest] };
		}

		if (!record) {
			return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
		}
		const passes = await kit.pipeline(
			"parts",
			parts,
			async (part) =>
				kit.agent(
					"find",
					"Trace outside input to operations in the added lines where that input can change what the operation does. Give one possible problem per trace. Quote the changed lines.",
					{
						target,
						role: "reader",
						label: "Find input traces",
						schema,
						evidence: [{ receipt: part.receipt, pages: [part.page] }],
						tools: {},
						check: (flows) =>
							flows.every((flow) => flow.quotes.every((place) => supported(part.page, place)))
								? undefined
								: "Quote the changed lines from this part.",
					},
				),
			async (flows, part) =>
				kit.parallel(
					"traces",
					flows.map((flow, index) => ({ id: String(index), flow })),
					async ({ flow }): Promise<Answer> => {
						const result = await kit.agent(
							"refute",
							`Try to refute this trace. Return MET for operation-specific protection, DOES_NOT_APPLY for an internal value or no flow, NOT_MET if the problem holds, or COULD_NOT_DETERMINE for an unresolved trace. ${JSON.stringify(
								flow.statement,
							)}`,
							{
								target,
								role: "judge",
								label: "Refute the trace",
								schema: kit.answer,
								evidence: [{ receipt: part.receipt, pages: [part.page] }],
								focus: flow.quotes,
								tools: {},
							},
						);
						if (result.kind === "check" && result.judgment.outcome === "NOT_MET") {
							return {
								kind: "check",
								judgment: {
									outcome: "NOT_MET",
									summary: result.judgment.summary,
									findings: [flow],
								},
							};
						}
						return result;
					},
				),
		);
		const results = passes.flatMap((pass): readonly Branch<Answer>[] =>
			pass.ok ? pass.value : [pass],
		);

		const summary = "No added line lets outside input reach such an operation.";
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
