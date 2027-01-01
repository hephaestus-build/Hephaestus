import type {
	Workflow,
	Answer,
	Read,
	Meta,
	Page,
	Quote,
	Claim,
	Finding,
	Branch,
} from "@hephaestus/workflow";

export const meta = {
	name: "Write informative commit subjects",
	inputs: ["description", "commits", "targets"],
	roles: { judge: { kind: "language", required: true } },
} satisfies Meta;

export default (async (kit) => {
	const { targets, each, answer, parallel } = kit;
	const scopes = ["description", "commits"] as const;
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

		const record = evidence.find((r) => r.receipt.scope === "description")?.pages[0];
		if (!record) {
			return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
		}
		const commits = [];
		const series = evidence.filter((r) => r.receipt.scope === "commits");
		const groups = Map.groupBy(
			series.flatMap((r) => r.pages),
			(p) => p.path.split(":")[0],
		);
		for (const [sha, pages] of groups) {
			if (sha === undefined || sha === "") {
				return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
			}
			const value = (field: string) => pages.find((p) => p.path === `${sha}:${field}`);
			const message = value("message");
			const count = value("parentCount")?.text;
			const source = series.find((r) => message !== undefined && r.pages.includes(message));
			if (
				value("sha")?.text !== sha ||
				count === undefined ||
				!/^[0-9]+$/u.test(count) ||
				!message ||
				!source
			) {
				return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
			}
			if (Number(count) > 1) {
				continue;
			}
			commits.push({
				id: message.id,
				evidence: [{ receipt: source.receipt, pages: [message] }],
				facts: { sha, subject: message.text.split(/\r?\n/u)[0] },
			});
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
		const checks = await parallel("commits", commits, async (commit) =>
			kit.agent(
				"judge",
				`Decide whether this subject names a specific action and object. Ignore the body. ${JSON.stringify(commit.facts)}`,
				{
					tools: false,
					label: "Check the commit subject",
					role: "judge",
					schema: answer,
					target,
					evidence: commit.evidence,
					check: (value) =>
						value.kind === "check" && ["MET", "NOT_MET"].includes(value.judgment.outcome)
							? undefined
							: "Give a judgment for this commit.",
				},
			),
		);
		return combine(checks);
	});
}) satisfies Workflow;
function combine(checks: readonly Branch<Answer>[]): Answer {
	const missing: Read["receipt"]["omitted"][number][] = [];
	const findings: Finding[] = [];
	const claims: Claim[] = [];
	for (const check of checks) {
		if (!check.ok) {
			missing.push({ reason: check.reason });
			continue;
		}
		const result = check.value;
		if (result.kind === "check" && result.judgment.outcome === "NOT_MET") {
			findings.push(...result.judgment.findings);
		} else if (result.kind === "check" && result.judgment.outcome === "MET") {
			claims.push(...result.judgment.evidence);
		} else {
			missing.push({ reason: "INVALID_ANSWER" });
		}
	}
	const [problem, ...others] = findings;
	if (problem) {
		return {
			kind: "check",
			judgment: {
				outcome: "NOT_MET",
				summary: "Some commit subjects lack specific information.",
				findings: [problem, ...others],
			},
		};
	}
	const [gap, ...gaps] = missing;
	if (gap) {
		return { kind: "partial", missing: [gap, ...gaps] };
	}
	const [claim, ...claimsLeft] = claims;
	if (!claim) {
		return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
	}
	return {
		kind: "check",
		judgment: {
			outcome: "MET",
			summary: "Each authored subject names a specific change.",
			evidence: [claim, ...claimsLeft],
		},
	};
}

function cite({ source, revision, from, to, text }: Page): Quote {
	return { source, revision, from, to, quote: text };
}
