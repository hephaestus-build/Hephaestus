import {
	decideEach,
	judge,
	parallel,
	type Person,
	type Practice,
	type Workflow,
	type Result,
	result,
	work,
	z,
} from "@hephaestus/workflow";

export const meta = {
	name: "Resolve review threads before merging",
	phases: [{ title: "Judge the review state at merge" }],
};

async function check(practice: Practice, person: Person | null): Promise<Result> {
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
	const reviews = await pr.reviews();
	const { inline, general } = await pr.comments();
	const { threads, decisions } = reviews ?? { threads: [], decisions: [] };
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
	const commentsByThread = Map.groupBy(inline ?? [], ({ thread }) => thread);
	if (reviews === null || !Number.isFinite(merge)) {
		return {
			outcome: "COULD_NOT_DETERMINE",
			reason: "The captured work does not establish the review state at merge.",
		};
	}
	const approvalsByReviewer = Map.groupBy(
		decisions.filter(
			(decision) =>
				decision.state === "APPROVED" &&
				decision.dismissed !== true &&
				atMerge(decision.submittedAt) === "before",
		),
		(decision) => decision.author,
	);
	const threadFacts = threads.map((thread) => {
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
		return { kind: "thread", ...thread, status, opened, resolved, notes };
	});
	const mergePlace = pr.evidence("merged_at");
	const decisionFacts = decisions.map((decision) => ({
		...decision,
		when: atMerge(decision.submittedAt),
		laterApproval:
			decision.state === "CHANGES_REQUESTED" && decision.author !== undefined
				? (approvalsByReviewer
						.get(decision.author)
						?.find(
							(approval) =>
								Date.parse(approval.submittedAt ?? "") > Date.parse(decision.submittedAt ?? ""),
						)?.evidence ?? null)
				: null,
	}));
	const notes = [...(inline ?? []), ...(general ?? [])].map((note) => ({
		...note,
		when: atMerge(note.createdAt),
	}));
	const gates = [
		...threadFacts,
		...decisionFacts
			.filter(
				(decision) =>
					decision.state === "CHANGES_REQUESTED" || (decision.body?.trim().length ?? 0) > 0,
			)
			.map((decision) => ({ kind: "decision", ...decision })),
		...notes
			.filter((note) => note.author !== author && note.when !== "after")
			.map((note) => ({ kind: "comment", ...note })),
	];
	const captured = JSON.stringify({ author, merge: mergePlace, decisions: decisionFacts, notes });
	const gateData = JSON.stringify(gates);
	const answers = await decideEach(
		`${judge(practice, person)}\nAssess the item as a possible gate at merge. Check the discussion for any explicit hold or waiver.`,
		z.array(z.json()).parse(JSON.parse(gateData)),
		{
			phase: "Judge the review state at merge",
			schema: result,
			data: z.json().parse(JSON.parse(captured)),
		},
	);
	const problems = answers.flatMap(({ verdict }) =>
		verdict.outcome === "NOT_MET" ? verdict.problems : [],
	);
	if (problems.length > 0) {
		return {
			outcome: "NOT_MET",
			reason: "The change merged while review gates still stood.",
			problems,
		};
	}
	const uncertain = answers.flatMap(({ verdict }) =>
		verdict.outcome === "COULD_NOT_DETERMINE" ? [verdict] : [],
	);
	if (uncertain.length > 0) {
		return {
			outcome: "COULD_NOT_DETERMINE",
			reason: "The captured discussion leaves some gates unsettled at the merge.",
			open: uncertain.flatMap(({ open }) => open ?? []),
		};
	}
	return {
		outcome: "MET",
		reason: "Every captured gate was settled before the merge.",
		evidence: [
			mergePlace,
			...answers.flatMap(({ verdict }) =>
				verdict.outcome === "MET" ? (verdict.evidence ?? []) : [],
			),
		],
	};
}

export default (async ({ practices }) => {
	const answers = await parallel(
		practices.flatMap((practice) =>
			(practice.people.length === 0 ? [null] : practice.people).map((person) => async () => ({
				...(await check(practice, person)),
				practice: practice.key,
				person: person?.id ?? null,
			})),
		),
	);
	return answers.filter((answer) => answer !== null);
}) satisfies Workflow;
