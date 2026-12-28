import { agent, judge, type Practice, result, work, z } from "@hephaestus/workflow";

export const meta = {
	name: "Respond to each review comment",
	phases: [{ title: "Match reviewer requests to responses" }],
};

const report = z.object({
	notes: z.array(z.object({ index: z.int(), assessment: z.string().min(1) })),
	result,
});

export default async function review({ practice }: { practice: Practice }) {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const { author } = change;
	const { inline, general } = await pr.comments();
	const { threads, decisions, captured } = await pr.reviews();
	const commits = await pr.commits();
	if (!inline || !general || !captured) {
		throw new Error("The review discussion is unavailable.");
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
		if (!someoneElse(note)) {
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
	const facts = JSON.stringify({
		change,
		notes,
		requests,
		commits,
	});
	const assessment = await agent(
		`${judge(practice)}\nFor each reviewer note, decide if it asks for something and trace any response.`,
		{
			phase: "Match reviewer requests to responses",
			data: z.json().parse(JSON.parse(facts)),
			schema: report,
			check: (answer: z.output<typeof report>) => {
				const seen = new Set(answer.notes.map(({ index }) => index));
				return seen.size !== answer.notes.length ||
					seen.size !== requests.length ||
					requests.some(({ index }) => !seen.has(index))
					? "Assess each reviewer note once."
					: undefined;
			},
		},
	);
	return assessment.result;
}
