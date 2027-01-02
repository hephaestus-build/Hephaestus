import type {
	Workflow,
	Read,
	Answer,
	Meta,
	Page,
	Quote,
	Branch,
	Claim,
	Finding,
} from "@hephaestus/workflow";

export const meta = {
	name: "Resolve review threads before merging",
	inputs: ["text", "review", "comment", "thread", "targets"],
	roles: { judge: { kind: "decision", required: true } },
} satisfies Meta;
export default (async (kit) => {
	const scopes = ["text", "review", "comment", "thread"] as const;
	const evidence: Read[] = [];
	const missing: Read["receipt"]["omitted"][number][] = [];
	for (const scope of scopes) {
		let cursor: string | undefined;
		const seen = new Set<string>();
		for (;;) {
			const part = await kit.open({
				item: kit.pin.work,
				partType: scope,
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
	return kit.each("targets", kit.targets, async (target): Promise<Answer> => {
		const [first, ...rest] = missing;
		if (first) {
			return { kind: "partial", missing: [first, ...rest] };
		}

		const description = evidence.filter((r) => r.receipt.scope === "text").flatMap((r) => r.pages);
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
		const pages = evidence.filter((r) => r.receipt.scope === "review").flatMap((r) => r.pages);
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
		const merge = timeOf(change.mergedAt);
		if (!Number.isFinite(merge)) {
			return undecided(quotes);
		}
		const comments = members(
			evidence.filter((r) => r.receipt.scope === "comment").flatMap((r) => r.pages),
			people,
		);
		const states = statesOf(
			evidence.filter((r) => r.receipt.scope === "thread").flatMap((r) => r.pages),
		);
		const threads = [
			...Map.groupBy(
				comments.filter((c) => c.thread !== undefined),
				(c) => c.thread,
			),
		].map(([thread, notes]) => ({
			thread,
			comments: notes,
			...states.get(thread),
		}));
		const { gates, decisions, notes } = atReview(merge, threads, rows, comments);
		const results = await kit.parallel(
			"gates",
			gates.map((gate, index) => ({ id: String(index), gate })),
			async ({ gate }) =>
				kit.agent(
					"judge",
					`Assess this item as a possible gate at merge. Use zero-based indices into decisions and notes. Match notes to threads by thread ID. Check the full discussion for explicit holds and waivers. Keep tied or conflicting dates uncertain.\n${JSON.stringify(
						{ gate, decisions, notes },
					)}`,
					{
						role: "judge",
						label: "Judge the review state at merge",
						schema: kit.answer,
						evidence,
						target,
						tools: {},
					},
				),
		);
		const summary = "No captured review gate still stood at the merge.";
		return combine(results, {
			kind: "check",
			judgment: {
				outcome: "MET",
				summary,
				evidence: [{ kind: "observed", statement: summary, quotes }],
			},
		});
	});
}) satisfies Workflow;
function cite({ source, revision, from, to, text }: Page): Quote {
	return { source, revision, from, to, quote: text };
}
function object(value: unknown): value is Record<string, unknown> {
	return value !== null && typeof value === "object" && !Array.isArray(value);
}
/** The state of each thread by its key, which its comments name. */
function statesOf(pages: Page[]) {
	const states = new Map<unknown, { resolution?: string; resolvedAt?: string }>();
	for (const { path, text } of pages) {
		const at = path.lastIndexOf(":");
		const state = states.get(path.slice(0, at)) ?? {};
		const field = path.slice(at + 1);
		if (field === "resolved") {
			state.resolution = text === "true" ? "RESOLVED" : "UNRESOLVED";
		} else if (field === "resolvedAt") {
			state.resolvedAt = text;
		}
		states.set(path.slice(0, at), state);
	}
	return states;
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
		const writer = group[0]?.writer;
		const key = writer && JSON.stringify([writer.serverId, writer.teamId, writer.subject]);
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
		[d.author, d.submittedAt, d.observedAt, d.body].every(
			(item) => item === undefined || typeof item === "string",
		)
	);
}
function undecided(quotes: readonly [Quote, ...Quote[]]): Answer {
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

function timeOf(value: unknown) {
	if (
		typeof value !== "string" ||
		!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:\d{2})$/u.test(value)
	) {
		return Number.NaN;
	}
	return Date.parse(value);
}
function atReview(
	merge: number,
	threads: Record<string, unknown>[],
	rows: Decision[],
	comments: Record<string, unknown>[],
) {
	const atMerge = (time: unknown) => {
		const date = timeOf(time);
		if (date < merge) {
			return "before";
		}
		if (date > merge) {
			return "after";
		}
		return "unknown";
	};
	const notes = comments.map((note) => ({
		thread: note.thread,
		author: note.author,
		byAuthor: note.byAuthor,
		when: atMerge(note.createdAt),
	}));
	const commentsByThread = Map.groupBy(comments, (note) => note.thread);
	const threadFacts = threads.flatMap((thread) => {
		const { comments: remarks, resolution, ...facts } = thread;
		const replies = commentsByThread.get(thread.thread) ?? [];
		// A thread has no date of its own. Its first comment opened it.
		const first = Array.isArray(remarks) && object(remarks[0]) ? remarks[0] : undefined;
		const createdAt = first?.createdAt;
		const opened = atMerge(createdAt);
		const existed =
			opened === "before" || replies.some((note) => atMerge(note.createdAt) === "before");
		const resolved = atMerge(thread.resolvedAt);
		// Even two post-merge dates can put the resolution or a reply before the opening.
		const start = timeOf(createdAt);
		if (
			opened === "after" &&
			(typeof thread.resolvedAt !== "string" || timeOf(thread.resolvedAt) >= start) &&
			replies.every((note) => timeOf(note.createdAt) >= start)
		) {
			return [];
		}
		let status = "unknown";
		if (opened !== "after" && !(timeOf(thread.resolvedAt) < start)) {
			if (resolved === "before") {
				status = "resolved";
			} else if (existed && (resolution === "UNRESOLVED" || resolved === "after")) {
				status = "open";
			}
		}
		return { kind: "thread", ...facts, createdAt, resolution, status, opened, resolved };
	});

	const decisions = rows.map((d) => {
		const laterApproval =
			d.state === "CHANGES_REQUESTED" && d.author !== undefined
				? rows.findIndex(
						(approval) =>
							approval.author === d.author &&
							approval.state === "APPROVED" &&
							approval.dismissed !== true &&
							atMerge(approval.submittedAt) === "before" &&
							timeOf(approval.submittedAt) > timeOf(d.submittedAt),
					)
				: -1;
		return {
			...d,
			when: atMerge(d.submittedAt),
			laterApproval: laterApproval < 0 ? null : laterApproval,
		};
	});
	const gates = [
		...threadFacts,
		...decisions.flatMap((decision, index) =>
			(decision.when !== "after" ||
				(decision.observedAt !== undefined &&
					!(timeOf(decision.observedAt) >= timeOf(decision.submittedAt)))) &&
			(decision.state === "CHANGES_REQUESTED" || (decision.body?.trim().length ?? 0) > 0)
				? [{ kind: "decision", index }]
				: [],
		),
		...notes.flatMap((note, index) =>
			note.byAuthor !== true && note.when !== "after" ? [{ kind: "comment", index }] : [],
		),
	];

	return { gates, decisions, notes };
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
