import type { Workflow, Read, Answer, Meta, Page, Quote } from "@hephaestus/workflow";

export const meta = {
	name: "Merge only after someone else approved",
	inputs: ["description", "reviews", "targets"],
	roles: {},
} satisfies Meta;
export default (async (kit) => {
	const scopes = ["description", "reviews"] as const;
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
	return kit.each("targets", kit.targets, async (): Promise<Answer> => {
		const [first, ...rest] = missing;
		if (first) {
			return { kind: "partial", missing: [first, ...rest] };
		}

		const description = evidence
			.filter((r) => r.receipt.scope === "description")
			.flatMap((r) => r.pages);
		const record = description.find((p) => p.path === "state");
		if (!record || !["OPEN", "OPENED", "CLOSED", "MERGED", "LOCKED"].includes(record.text)) {
			return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
		}
		const change = {
			state: record.text,
			mergedAt: description.find((p) => p.path === "mergedAt")?.text,
			mergedByAuthor: description.find((p) => p.path === "mergedByAuthor")?.text === "true",
		};
		if (change.state !== "MERGED") {
			const summary = "The change has not merged.";
			return {
				kind: "check",
				judgment: {
					outcome: "DOES_NOT_APPLY",
					summary,
					evidence: [{ kind: "observed", statement: summary, quotes: [cite(record)] }],
				},
			};
		}
		const pages = evidence.filter((r) => r.receipt.scope === "reviews").flatMap((r) => r.pages);
		const people = new Map<string, string>();
		const rows: unknown[] = members(pages, people);
		if (!rows.every(validDecision)) {
			return { kind: "partial", missing: [{ reason: "INCOMPLETE" }] };
		}
		const quotes = [
			cite(record),
			...description.filter((p) => p.path === "mergedAt" || p.path === "mergedByAuthor").map(cite),
			...pages.map(cite),
		] as const;
		return decide(change, rows, quotes);
	});
}) satisfies Workflow;
function cite({ source, revision, from, to, text }: Page): Quote {
	return { source, revision, from, to, quote: text };
}
function object(value: unknown): value is Record<string, unknown> {
	return value !== null && typeof value === "object" && !Array.isArray(value);
}
function members(pages: Page[], people: Map<string, string>) {
	const groups = Map.groupBy(pages, (p) => p.path.slice(0, p.path.lastIndexOf(":")));
	return [...groups.values()].map((group) => {
		const fields = Object.fromEntries<string | boolean | undefined>(
			group.map((page) => {
				const key = page.path.slice(page.path.lastIndexOf(":") + 1);
				if (!["bot", "byAuthor", "dismissed"].includes(key)) {
					return [key, page.text] as const;
				}
				const value =
					page.text === "true" || page.text === "false" ? page.text === "true" : undefined;
				return [key, value] as const;
			}),
		);
		const byline = group[0]?.byline;
		const key = byline && JSON.stringify([byline.serverId, byline.teamId, byline.subject]);
		if (key !== undefined && !people.has(key)) {
			people.set(key, String(people.size + 1));
		}
		fields.author = key === undefined ? undefined : people.get(key);
		return fields;
	});
}

interface Decision {
	state: string;
	author?: string;
	byAuthor?: boolean;
	bot: boolean;
	submittedAt?: string;
	dismissed?: boolean;
	body?: string;
	observedAt?: string;
}
function validDecision(d: unknown): d is Decision {
	return (
		object(d) &&
		typeof d.state === "string" &&
		["COMMENTED", "APPROVED", "CHANGES_REQUESTED", "DISMISSED"].includes(d.state) &&
		typeof d.bot === "boolean" &&
		(d.dismissed === undefined || typeof d.dismissed === "boolean") &&
		(d.byAuthor === undefined || typeof d.byAuthor === "boolean") &&
		[d.author, d.submittedAt, d.observedAt, d.body].every(
			(item) => item === undefined || typeof item === "string",
		)
	);
}
type Quotes = readonly [Quote, ...Quote[]];
function undecided(quotes: Quotes): Answer {
	const summary = "The captured decisions do not settle the review state at the merge.";
	return {
		kind: "check",
		judgment: {
			outcome: "COULD_NOT_DETERMINE",
			summary,
			question: "Which review decisions and requests stood at the merge?",
			settledBy: "Dated decisions and withdrawals, with their accounts, through the merge.",
			evidence: [{ kind: "observed", statement: summary, quotes }],
		},
	};
}
const decisive = new Set(["APPROVED", "CHANGES_REQUESTED", "DISMISSED"]);

function standing(decisions: Decision[], mergeTime: number) {
	const eligible = decisions
		.filter(({ state }) => decisive.has(state))
		.map((decision) => ({ decision, time: Date.parse(decision.submittedAt ?? "") }))
		.filter(({ time }) => !(time > mergeTime));
	const together = Map.groupBy(eligible, ({ time }) => time);
	let approval: Decision | undefined;
	let request: Decision | undefined;

	const uncertain = eligible.filter(
		({ decision, time }) =>
			!Number.isFinite(time) ||
			time === mergeTime ||
			decision.dismissed === true ||
			decision.state === "DISMISSED" ||
			together.get(time)?.some((row) => row.decision.state !== decision.state) === true,
	);
	for (const { decision } of eligible
		.filter((row) => !uncertain.includes(row))
		.toSorted((a, b) => a.time - b.time)) {
		switch (decision.state) {
			case "APPROVED": {
				approval = decision;
				request = undefined;
				break;
			}
			case "CHANGES_REQUESTED": {
				approval = undefined;
				request = decision;
				break;
			}
			default: {
				break;
			}
		}
	}
	const couldFollow = (time: number, decision?: Decision) =>
		!(time < Date.parse(decision?.submittedAt ?? ""));
	const mayBlock = uncertain.some(
		({ decision, time }) =>
			["CHANGES_REQUESTED", "DISMISSED"].includes(decision.state) && couldFollow(time, approval),
	);
	const mayLift = uncertain.some(
		({ decision, time }) =>
			["APPROVED", "DISMISSED"].includes(decision.state) && couldFollow(time, request),
	);
	const approvalUnknown = uncertain.some(({ time }) => couldFollow(time, approval));
	return {
		approval: approvalUnknown ? undefined : approval,
		request: mayLift ? undefined : request,
		mayBlock: mayBlock || (mayLift && request !== undefined),
		unknown: approvalUnknown || mayLift,
	};
}

function decide(change: Record<string, unknown>, rows: Decision[], quotes: Quotes): Answer {
	const { mergedAt, mergedByAuthor } = change;
	const mergeTime = typeof mergedAt === "string" ? Date.parse(mergedAt) : Number.NaN;
	if (!Number.isFinite(mergeTime)) {
		return undecided(quotes);
	}
	const decisions = rows.filter((d) => !d.bot && d.byAuthor !== true);
	if (
		decisions.some(
			(d) => (d.byAuthor === undefined || d.dismissed === undefined) && decisive.has(d.state),
		)
	) {
		return undecided(quotes);
	}
	const people = Map.groupBy(
		decisions.filter((d) => d.author !== undefined && d.author !== ""),
		(d) => d.author,
	);
	const states = [...people.values()].map((group) => standing(group, mergeTime));
	if (states.some((s) => s.request !== undefined)) {
		return problem("A request for changes still stood at the merge.", "MAJOR", quotes);
	}
	const unassigned = decisions.filter(
		(d) =>
			(d.author ?? "") === "" &&
			decisive.has(d.state) &&
			!(Date.parse(d.submittedAt ?? "") > mergeTime),
	);
	const mayBlock =
		states.some((s) => s.mayBlock) ||
		unassigned.some((d) => d.state === "CHANGES_REQUESTED" || d.state === "DISMISSED");
	if (!mayBlock && states.some((s) => s.approval !== undefined)) {
		const summary = "Another person’s approval stood at the merge.";
		return {
			kind: "check",
			judgment: {
				outcome: "MET",
				summary,
				evidence: [{ kind: "observed", statement: summary, quotes }],
			},
		};
	}
	if (mayBlock || unassigned.length > 0 || states.some((s) => s.unknown)) {
		return undecided(quotes);
	}
	return problem(
		mergedByAuthor === true
			? "The author merged the change without another person’s approval."
			: "The change merged without another person’s approval.",
		"MINOR",
		quotes,
	);
}
function problem(summary: string, severity: "MINOR" | "MAJOR", quotes: Quotes): Answer {
	return {
		kind: "check",
		judgment: {
			outcome: "NOT_MET",
			summary,
			findings: [{ kind: "observed", statement: summary, severity, quotes }],
		},
	};
}
