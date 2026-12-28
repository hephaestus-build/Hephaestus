import {
	notRead,
	decideEach,
	judge,
	type Practice,
	type Result,
	result,
	work,
	z,
} from "@hephaestus/workflow";

export const meta = {
	name: "Track deferred review requests",
	phases: [{ title: "Match requests to follow-up" }],
};

export default async function review({ practice }: { practice: Practice }): Promise<Result> {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const { inline, general } = await pr
		.comments()
		.catch(() => notRead("The captured review discussion could not be read."));
	const { threads, decisions } =
		(await pr.reviews().catch(() => notRead("The captured review record is incomplete."))) ??
		notRead("The review record is unavailable.");
	if (!inline || !general) {
		notRead("The review discussion is unavailable.");
	}
	const linked =
		(await pr.linkedIssues()) ??
		notRead("scm.linked-work-items: The linked issue record is unavailable.");
	// A bare mention is useful context. Only an adopted issue can make this source necessary.
	const body = (change.body ?? "").replaceAll(
		/<!--[\s\S]*?-->|^\s*```[^\n]*\n[\s\S]*?^\s*```[^\n]*|^\s*>.*$|`[^`\n]+`/gmu,
		" ",
	);
	const adoption =
		/\b(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?|implement(?:s|ed)?|address(?:es|ed)?)\s*:?\s*(?<repo>[\w.-]+(?:\/[\w.-]+)+)?#(?<number>[1-9]\d*)(?![\w]|\.\d)/giu;
	const adopted = [...body.matchAll(adoption), ...(change.title ?? "").matchAll(adoption)];
	const own = change.repository_full_name.toLowerCase();
	const numbers = new Set(
		adopted
			.filter((match) => (match.groups?.repo ?? own).toLowerCase() === own)
			.map((match) => Number(match.groups?.number)),
	);
	const qualified = new Set(
		adopted.flatMap(({ groups }) =>
			groups?.repo === undefined || groups.number === undefined
				? []
				: [`${groups.repo.toLowerCase()}#${groups.number}`],
		),
	);
	const branchIssue = /(?:^|\/)(?<number>[1-9]\d*)-/u.exec(change.source_branch)?.groups?.number;
	const titleIssue = /^\s*\[?#(?<number>[1-9]\d*)(?![\w]|\.\d)/u.exec(change.title ?? "")?.groups
		?.number;
	for (const reference of [branchIssue, titleIssue]) {
		if (reference !== undefined) {
			numbers.add(Number(reference));
		}
	}

	const files = pr.change.files() ?? notRead("The change is unavailable.");
	// The core source counts as read only after the commit record is also read.
	await pr.commits();
	const notes = [
		...inline.map((note) => ({ ...note, kind: "inline" as const })),
		...general.map((note) => ({ ...note, kind: "conversation" as const })),
	];
	const requests = notes.flatMap((note, index) => {
		if (note.author === undefined || note.author === change.author) {
			return [];
		}
		const after = (date?: string) => Date.parse(date ?? "") > Date.parse(note.createdAt ?? "");
		const threadId = note.kind === "inline" ? note.thread : undefined;
		return [
			{
				index,
				note,
				thread:
					threadId === undefined
						? null
						: (threads.find(({ id }) => id === threadId)?.evidence ?? null),
				anchorFileChanged:
					note.kind === "inline" ? files.some(({ path }) => path === note.path) : null,
				laterNotesInThread: notes.flatMap((reply, i) =>
					reply.kind === "inline" &&
					threadId !== undefined &&
					reply.thread === threadId &&
					after(reply.createdAt)
						? [i]
						: [],
				),
				laterReviewerDecisions: decisions
					.filter((decision) => decision.author === note.author && after(decision.submittedAt))
					.map((decision) => ({ ...decision })),
			},
		];
	});
	const facts = JSON.stringify({ change, notes, items: linked.items });
	const requestData = JSON.stringify(requests);
	const items = z.array(z.json()).parse(JSON.parse(requestData));
	const answers = await decideEach(
		`${judge(practice)}\nTrace each request into the change, a follow-up issue or a waiver. Use the outcome for this request alone.`,
		items,
		{
			phase: "Match requests to follow-up",
			data: z.json().parse(JSON.parse(facts)),
			schema: result,
		},
	);
	const problems = answers.flatMap(({ verdict }) =>
		verdict.outcome === "NOT_MET" ? verdict.problems : [],
	);
	if (problems.length > 0) {
		if (
			linked.unresolved.some((number) => numbers.has(number)) ||
			linked.otherRepositories.some(
				({ reference, closing }) => closing || qualified.has(reference.toLowerCase()),
			) ||
			linked.items.some(
				(item) =>
					item.leftOut === true && (item.how === "closesOnMerge" || numbers.has(item.number)),
			)
		) {
			return notRead(
				"scm.linked-work-items: The capture does not include an issue this change adopts.",
			);
		}
		return {
			outcome: "NOT_MET",
			reason: "Some deferred requests lack a recorded follow-up or waiver.",
			problems,
		};
	}
	const open = answers.flatMap(({ verdict }) =>
		verdict.outcome === "COULD_NOT_DETERMINE" ? verdict.open : [],
	);
	if (open.length > 0) {
		return {
			outcome: "COULD_NOT_DETERMINE",
			reason: "The discussion leaves some deferrals unclear.",
			open,
		};
	}
	const evidence = answers.flatMap(({ verdict }) =>
		verdict.outcome === "MET" ? verdict.evidence : [],
	);
	return evidence.length > 0
		? {
				outcome: "MET",
				reason: "Each deferred request has a recorded follow-up or waiver.",
				evidence,
			}
		: {
				outcome: "DOES_NOT_APPLY",
				reason: "The change has no deferred reviewer requests.",
				evidence: [change.evidence],
			};
}
