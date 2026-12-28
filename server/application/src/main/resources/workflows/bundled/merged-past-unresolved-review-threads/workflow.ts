import { agent, judge, type Practice, result, work, z } from "@hephaestus/workflow";

export const meta = {
	name: "Resolve review threads before merging",
	phases: [{ title: "Judge the review state at merge" }],
};

const report = z.object({
	threads: z.array(z.object({ index: z.int(), assessment: z.string().min(1) })),
	result,
});

export default async function review({ practice }: { practice: Practice }) {
	const pr = work.as("scm.pull_request");
	const { state, mergedAt, author } = pr.record;
	if (state !== "MERGED") {
		return {
			outcome: "DOES_NOT_APPLY" as const,
			reason: "The change has not merged.",
			evidence: [pr.evidence("state")],
		};
	}
	const merge = Date.parse(mergedAt ?? "");
	const { threads, decisions, captured } = await pr.reviews();
	const { inline, general } = await pr.comments();
	if (!captured || !inline || !general || !Number.isFinite(merge)) {
		throw new Error("The capture does not establish the merge time and the review discussion.");
	}
	const atMerge = (time?: string) => {
		const date = Date.parse(time ?? "");
		if (date < merge) {
			return "before";
		}
		if (date > merge) {
			return "after";
		}
		return "unknown";
	};
	const commentsByThread = Map.groupBy(inline, ({ thread }) => thread);
	const approvalsByReviewer = Map.groupBy(
		decisions.filter(
			(decision) =>
				decision.state === "APPROVED" &&
				decision.dismissed !== true &&
				atMerge(decision.submittedAt) === "before",
		),
		(decision) => decision.author,
	);
	const threadFacts = threads.map((thread, index) => {
		const notes = thread.id === undefined ? [] : (commentsByThread.get(thread.id) ?? []);
		const opened = atMerge(thread.createdAt);
		const existed =
			opened === "before" || notes.some((note) => atMerge(note.createdAt) === "before");
		const resolved = atMerge(thread.resolvedAt);
		let status = "unknown";
		if (opened === "after") {
			status = "not opened";
		} else if (resolved === "before") {
			status = "resolved";
		} else if (existed && (thread.state === "UNRESOLVED" || resolved === "after")) {
			status = "open";
		}
		return { index, ...thread, status, opened, resolved, notes };
	});
	const facts = JSON.stringify({
		author,
		mergedAt,
		merge: pr.evidence("merged_at"),
		threads: threadFacts,
		decisions: decisions.map((d) => ({
			...d,
			when: atMerge(d.submittedAt),
			laterApproval:
				d.state === "CHANGES_REQUESTED" && d.author !== undefined
					? (approvalsByReviewer
							.get(d.author)
							?.find(
								(approval) =>
									Date.parse(approval.submittedAt ?? "") > Date.parse(d.submittedAt ?? ""),
							)?.evidence ?? null)
					: null,
		})),
		discussion: general,
	});
	const assessment = await agent(
		`${judge(practice)}\nAssess the threads and decisions at the merge. Read the discussion for any explicit hold or waiver.`,
		{
			phase: "Judge the review state at merge",
			data: z.json().parse(JSON.parse(facts)),
			schema: report,
			check: (answer: z.output<typeof report>) => {
				const seen = new Set(answer.threads.map(({ index }) => index));
				return seen.size !== answer.threads.length ||
					seen.size !== threadFacts.length ||
					threadFacts.some(({ index }) => !seen.has(index))
					? "Assess each captured thread once."
					: undefined;
			},
		},
	);
	return assessment.result;
}
