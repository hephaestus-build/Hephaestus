import type {
	Workflow,
	Answer,
	Read,
	Meta,
	Page,
	Quote,
	Branch,
	Claim,
	Finding,
} from "@hephaestus/workflow";

export const meta = {
	name: "Keep each commit to one change",
	inputs: ["record", "commits", "change", "targets"],
	roles: { judge: { kind: "language", required: true } },
} satisfies Meta;

export default (async (kit) => {
	const scopes = ["record", "commits", "change"] as const;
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

		const record = evidence.find((r) => r.receipt.scope === "record")?.pages[0];
		if (!record) {
			return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
		}
		const commits = [];
		for (const part of evidence.filter((r) => r.receipt.scope === "commits")) {
			for (const page of part.pages) {
				const c = parse(page.text);
				if (
					!c ||
					!Array.isArray(c.parents) ||
					typeof c.message !== "string" ||
					typeof c.sha !== "string"
				) {
					return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
				}
				if (c.parents.length > 1) {
					continue;
				}
				if (
					!Array.isArray(c.files) ||
					!c.files.every(
						(file: unknown) =>
							object(file) && typeof file.path === "string" && typeof file.status === "string",
					)
				) {
					return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
				}
				commits.push({ id: page.id, page, receipt: part.receipt });
			}
		}
		if (commits.length === 0) {
			return {
				kind: "check",
				judgment: {
					outcome: "DOES_NOT_APPLY",
					summary: "The series contains no authored commits.",
					evidence: [
						{
							kind: "observed",
							statement: "The change has no authored commits.",
							quotes: [cite(record)],
						},
					],
				},
			};
		}
		const checks = await kit.parallel("commits", commits, async (commit) =>
			kit.agent(
				"judge",
				`Assess this commit’s own subject, body and files. Keep previous names and counts. Use the final paths only for context. ${JSON.stringify(
					{
						paths: evidence
							.filter((r) => r.receipt.scope === "change")
							.flatMap((r) => r.pages.map((p) => p.path)),
					},
				)}`,
				{
					label: meta.name,
					role: "judge",
					schema: kit.answer,
					target,
					evidence: [{ receipt: commit.receipt, pages: [commit.page] }],
					check: (value) =>
						value.kind === "check" && value.judgment.outcome !== "DOES_NOT_APPLY"
							? undefined
							: "Give a judgment for this commit.",
					tools: { allow: ["open", "search", "follow"] },
				},
			),
		);
		return combine(checks, { kind: "partial", missing: [{ reason: "INCOMPLETE" }] });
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

function cite({ source, revision, from, to, text }: Page): Quote {
	return { source, revision, from, to, quote: text };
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
