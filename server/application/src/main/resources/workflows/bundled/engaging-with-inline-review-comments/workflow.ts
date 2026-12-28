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
	name: "Respond to each review comment",
	phases: [{ title: "Match reviewer requests to responses" }],
};

export default async function review({ practice }: { practice: Practice }): Promise<Result> {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const { author } = change;
	const { inline, general } = await pr
		.comments()
		.catch(() => notRead("The captured review discussion could not be read."));
	const { threads, decisions } =
		(await pr.reviews().catch(() => notRead("The captured review record is incomplete."))) ??
		notRead("The review record is unavailable.");
	const commits = await pr.commits();
	const paths = (pr.change.files() ?? notRead("The change is unavailable.")).map(
		({ path }) => path,
	);
	if (!inline || !general) {
		notRead("The review discussion is unavailable.");
	}

	const mergeOrClose = Date.parse(change.mergedAt ?? change.closed_at ?? "");
	const someoneElse = (note: { author?: string }) =>
		note.author !== undefined && note.author !== author;
	const notes = [
		...inline.map((note) => ({ ...note, kind: "inline" as const })),
		...general.map((note) => ({ ...note, kind: "conversation" as const })),
		...decisions
			.filter((decision) => (decision.body?.trim().length ?? 0) > 0)
			.map((decision) => ({
				...decision,
				createdAt: decision.submittedAt,
				kind: "decision" as const,
			})),
	];
	const requests = notes.flatMap((note, index) => {
		const collapsed =
			note.kind === "inline" &&
			note.author === author &&
			note.id !== undefined &&
			inline.some((reply) => reply.author === author && reply.inReplyTo === note.id);
		if (!someoneElse(note) && !collapsed) {
			return [];
		}
		const time = Date.parse(note.createdAt ?? "");
		const after = (date?: string) => Date.parse(date ?? "") > time;
		const threadId = note.kind === "inline" ? note.thread : undefined;
		const thread =
			threadId === undefined ? null : (threads.find((row) => row.id === threadId) ?? null);
		return [
			{
				index,
				note,
				thread: thread && { ...thread },
				afterHandoff:
					Number.isFinite(time) && Number.isFinite(mergeOrClose) ? time > mergeOrClose : null,
				replies: notes.flatMap((reply, i) =>
					reply.kind === "inline" &&
					threadId !== undefined &&
					reply.thread === threadId &&
					reply.author === author &&
					after(reply.createdAt)
						? [i]
						: [],
				),
				laterReviewerNotes: notes.flatMap((reply, i) =>
					reply.author === note.author && after(reply.createdAt) ? [i] : [],
				),
				laterCommits:
					commits?.flatMap((commit, i) => (after(commit.committedAt) ? [i] : [])) ?? null,
			},
		];
	});
	const facts = JSON.stringify({ change, notes, commits, paths });
	const requestData = JSON.stringify(requests);
	const items = z.array(z.json()).parse(JSON.parse(requestData));
	const assessments = await decideEach(
		`${judge(practice)}\nDecide if each note asks for something and trace any response. Use the outcome for this note alone.`,
		items,
		{
			phase: "Match reviewer requests to responses",
			data: z.json().parse(JSON.parse(facts)),
			schema: result,
		},
	);
	const problems = assessments.flatMap(({ verdict }) =>
		verdict.outcome === "NOT_MET" ? verdict.problems : [],
	);
	if (problems.length > 0) {
		if (commits === null) {
			return notRead("The commit record is unavailable to check unanswered requests.");
		}
		return {
			outcome: "NOT_MET",
			reason: "Some reviewer requests have no recorded response.",
			problems,
		};
	}
	const met = assessments.flatMap(({ verdict }) =>
		verdict.outcome === "MET" ? verdict.evidence : [],
	);
	const open = assessments.flatMap(({ verdict }, index) =>
		verdict.outcome === "COULD_NOT_DETERMINE" &&
		(met.length === 0 || requests[index]?.afterHandoff !== true)
			? verdict.open
			: [],
	);
	if (open.length > 0) {
		return {
			outcome: "COULD_NOT_DETERMINE",
			reason: "The discussion leaves some responses unclear.",
			open,
		};
	}
	return met.length > 0
		? {
				outcome: "MET",
				reason: "The author visibly responded to every substantive request under review.",
				evidence: met,
			}
		: {
				outcome: "DOES_NOT_APPLY",
				reason: "No reviewer note asks for something in this change.",
				evidence: [change.evidence],
			};
}
