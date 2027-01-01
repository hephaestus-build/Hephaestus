import {
	decideEach,
	judge,
	perPerson,
	type Person,
	type Practice,
	type Workflow,
	type ReviewCheck,
	reviewCheck,
	work,
	z,
} from "@hephaestus/workflow";

export const meta = {
	name: "Resolve review threads before merging",
	phases: [{ title: "Judge the review state at merge" }],
};

const timestamp = z.iso.datetime({ offset: true });
const timeOf = (time?: string) => {
	const parsed = timestamp.safeParse(time);
	return parsed.success ? Date.parse(parsed.data) : Number.NaN;
};

async function check(practice: Practice, person: Person | null): Promise<ReviewCheck> {
	const pr = work.as("scm.pull_request");
	const { state, mergedAt, author } = pr.record;
	if (state !== "MERGED") {
		return {
			outcome: "DOES_NOT_APPLY" as const,
			reason: "The change has not merged.",
			evidence: [pr.evidence("state")],
		};
	}
	const merge = timeOf(mergedAt);
	const reviews = await pr.reviews();
	const { inline, general } = await pr.comments();
	if (reviews === null || inline === null || general === null) {
		throw new Error("The review history or discussion is missing.");
	}
	const { threads, decisions } = reviews;
	const atMerge = (time?: string) => {
		const date = timeOf(time);
		if (date < merge) {
			return "before";
		}
		if (date > merge) {
			return "after";
		}
		return "unknown";
	};
	if (!Number.isFinite(merge)) {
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
	// The captured body line already contains the comment. A compact record can lack a line for it.
	const notes = [...inline, ...general].map(({ body, ...note }) => ({
		...note,
		...(note.recordLine === 0 ? { body } : {}),
		when: atMerge(note.createdAt),
	}));
	const commentsByThread = Map.groupBy(inline, ({ thread }) => thread);
	const threadFacts = threads.flatMap((thread) => {
		const comments = thread.id === undefined ? [] : (commentsByThread.get(thread.id) ?? []);
		const opened = atMerge(thread.createdAt);
		const existed =
			opened === "before" || comments.some((note) => atMerge(note.createdAt) === "before");
		const resolved = atMerge(thread.resolvedAt);
		// Even two post-merge dates can put the resolution or a reply before the opening.
		const start = timeOf(thread.createdAt);
		if (
			opened === "after" &&
			(thread.resolvedAt === undefined || timeOf(thread.resolvedAt) >= start) &&
			comments.every((note) => timeOf(note.createdAt) >= start)
		) {
			return [];
		}
		let status = "unknown";
		if (opened !== "after" && !(timeOf(thread.resolvedAt) < start)) {
			if (resolved === "before") {
				status = "resolved";
			} else if (existed && (thread.state === "UNRESOLVED" || resolved === "after")) {
				status = "open";
			}
		}
		return { kind: "thread", ...thread, status, opened, resolved };
	});
	const mergePlace = pr.evidence("merged_at");
	const decisionFacts = decisions.map((decision) => ({
		...decision,
		when: atMerge(decision.submittedAt),
		laterApproval:
			decision.state === "CHANGES_REQUESTED" && decision.author !== undefined
				? (approvalsByReviewer
						.get(decision.author)
						?.find((approval) => timeOf(approval.submittedAt) > timeOf(decision.submittedAt))
						?.evidence ?? null)
				: null,
	}));
	const gates = [
		...threadFacts,
		...decisionFacts.flatMap((decision, index) =>
			(decision.when !== "after" ||
				(decision.observedAt !== undefined &&
					!(timeOf(decision.observedAt) >= timeOf(decision.submittedAt)))) &&
			(decision.state === "CHANGES_REQUESTED" || (decision.body?.trim().length ?? 0) > 0)
				? [{ kind: "decision", index }]
				: [],
		),
		...notes.flatMap((note, index) =>
			!note.leftOut &&
			(note.author === undefined || note.author !== author) &&
			note.when !== "after"
				? [{ kind: "comment", index }]
				: [],
		),
	];
	const data = { author, merge: mergePlace, decisions: decisionFacts, notes };
	const answers = await decideEach(
		`${judge(practice, person)}\nAssess the item as a possible gate at merge. Use zero-based indices into decisions and notes for decision and comment items. Match notes to threads by thread ID. Check the full discussion for explicit holds and waivers. Keep tied or conflicting dates uncertain.`,
		gates,
		{
			phase: "Judge the review state at merge",
			schema: reviewCheck,
			data,
		},
	);
	const findings = answers.flatMap(({ verdict }) =>
		verdict.outcome === "NOT_MET" ? verdict.findings : [],
	);
	if (findings.length > 0) {
		return {
			outcome: "NOT_MET",
			reason: "The change merged while review gates still stood.",
			findings,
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
		reason: "No captured review gate still stood at the merge.",
		evidence: [
			mergePlace,
			...threads.map(({ evidence }) => evidence),
			...decisions.map(({ evidence }) => evidence),
			...answers.flatMap(({ verdict }) =>
				verdict.outcome === "MET" ? (verdict.evidence ?? []) : [],
			),
		],
	};
}

export default (async ({ practices }) => perPerson(practices, check)) satisfies Workflow;
