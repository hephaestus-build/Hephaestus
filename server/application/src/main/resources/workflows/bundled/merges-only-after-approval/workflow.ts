import { perPerson, type ReviewCheck, type Workflow, type WorkViews, work } from "@hephaestus/workflow";

export const meta = {
	name: "Merge only after someone else approved",
	phases: [{ title: "Compare decisions with the merge" }],
	models: [],
};

type Decision = NonNullable<
	Awaited<ReturnType<WorkViews["scm.pull_request"]["reviews"]>>
>["decisions"][number];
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

async function check(): Promise<ReviewCheck> {
	const pr = work.as("scm.pull_request");
	const { state, mergedAt, merged_by, author, author_id } = pr.record;
	if (state !== "MERGED") {
		return {
			outcome: "DOES_NOT_APPLY",
			reason: "The change has not merged.",
			evidence: [pr.evidence("state")],
		};
	}
	const mergeTime = Date.parse(mergedAt ?? "");
	const reviews = await pr.reviews();
	if (
		reviews === null ||
		(merged_by ?? "") === "" ||
		(author ?? "") === "" ||
		!Number.isFinite(mergeTime)
	) {
		return {
			outcome: "COULD_NOT_DETERMINE",
			reason:
				"The capture does not establish the author, merger, merge time, and review decisions.",
		};
	}

	const merge = [pr.evidence("merged_at"), pr.evidence("merged_by")];
	const decisions = reviews.decisions.filter(
		(decision) =>
			!decision.bot &&
			decision.author !== author &&
			(author_id === undefined || decision.authorId !== author_id),
	);
	const people = Map.groupBy(
		decisions.filter((decision) => (decision.author ?? "") !== ""),
		(decision) => decision.author,
	);
	const states = [...people.values()].map((rows) => standing(rows, mergeTime));
	const blocked = states.find((value) => value.request !== undefined)?.request;
	if (blocked !== undefined) {
		return {
			outcome: "NOT_MET",
			reason: "A request for changes still stood at the merge.",
			findings: [
				{
					evidence: [blocked.evidence, ...merge],
					what: "The change merged with a standing request for changes.",
					severity: "MAJOR",
				},
			],
		};
	}
	const unassigned = decisions.filter(
		(decision) =>
			(decision.author ?? "") === "" &&
			decisive.has(decision.state) &&
			!(Date.parse(decision.submittedAt ?? "") > mergeTime),
	);
	const mayBlock =
		states.some((value) => value.mayBlock) ||
		unassigned.some(
			({ state: decision }) => decision === "CHANGES_REQUESTED" || decision === "DISMISSED",
		);
	const approved = states.find((value) => value.approval !== undefined)?.approval;
	if (approved !== undefined && !mayBlock) {
		return {
			outcome: "MET",
			reason: "Another person’s approval stood at the merge.",
			evidence: [approved.evidence, ...merge],
		};
	}
	if (
		mayBlock ||
		!reviews.decisionHistoryComplete ||
		unassigned.length > 0 ||
		states.some((value) => value.unknown)
	) {
		return {
			outcome: "COULD_NOT_DETERMINE",
			reason: "The captured decisions do not settle the review state at the merge.",
			open: [
				{
					question: "Did another person’s approval stand without a request for changes?",
					settledBy:
						"Dated review decisions and withdrawals, with their accounts, through the merge.",
				},
			],
			evidence: merge,
		};
	}
	return {
		outcome: "NOT_MET",
		reason: "The change merged without another person’s approval.",
		findings: [
			{
				evidence: merge,
				what: "No approval by another person stood at the merge.",
				severity: "MINOR",
				missing: "An approval by another person before the merge.",
			},
		],
	};
}

export default (async ({ practices }) => perPerson(practices, check)) satisfies Workflow;
