import { agent, judge, type Practice, result, work, z } from "@hephaestus/workflow";

export const meta = {
	name: "Track deferred review requests",
	phases: [{ title: "Match requests to follow-up" }],
};

const report = z.object({
	notes: z.array(z.object({ index: z.int(), assessment: z.string().min(1) })),
	result,
});

export default async function review({ practice }: { practice: Practice }) {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const { inline, general } = await pr.comments();
	const { threads, decisions, captured } = await pr.reviews();
	if (!inline || !general || !captured) {
		throw new Error("The review discussion is unavailable.");
	}
	const linked = await pr.linkedIssues();
	const { files } = pr.change;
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
				thread:
					threadId === undefined
						? null
						: (threads.find(({ id }) => id === threadId)?.evidence ?? null),
				anchorFileChanged: note.kind === "inline" ? files.has(note.path) : null,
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
	const facts = JSON.stringify({
		change,
		notes,
		requests,
		items: linked?.items.map((item) => ({ ...item })) ?? null,
	});
	const assessment = await agent(
		`${judge(practice)}\nFor each reviewer note, trace any request into the change, a follow-up issue or a waiver.`,
		{
			phase: "Match requests to follow-up",
			data: z.json().parse(JSON.parse(facts)),
			schema: report,
			check: ({ notes: assessed }: z.output<typeof report>) => {
				const seen = new Set(assessed.map(({ index }) => index));
				return seen.size !== assessed.length ||
					seen.size !== requests.length ||
					requests.some(({ index }) => !seen.has(index))
					? "Assess each reviewer note once."
					: undefined;
			},
		},
	);
	return assessment.result;
}
