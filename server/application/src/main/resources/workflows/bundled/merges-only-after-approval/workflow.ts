import { type Result, type WorkViews, work } from "@hephaestus/workflow";

export const meta = {
	name: "Merge only after someone else approved",
	phases: [{ title: "Compare decisions with the merge" }],
	models: [],
};

type Decision = Awaited<ReturnType<WorkViews["scm.pull_request"]["reviews"]>>["decisions"][number];

const couldAffect = (time: number, prev: number) => !Number.isFinite(time) || !(time < prev);

function standing(decisions: Decision[], mergeTime: number) {
	let approval: Decision | undefined;
	let request: Decision | undefined;
	let withdrawal: Decision | undefined;
	const rows = decisions.map((decision) => ({
		decision,
		time: Date.parse(decision.submittedAt ?? ""),
	}));
	const simultaneous = Map.groupBy(rows, ({ time }) => time);
	const dated = rows.filter(({ time }) => time < mergeTime).toSorted((a, b) => a.time - b.time);
	for (const { decision } of dated) {
		if (decision.dismissed === true || decision.state === "DISMISSED") {
			continue;
		}
		switch (decision.state) {
			case "APPROVED": {
				approval = decision;
				request = undefined;
				break;
			}
			case "CHANGES_REQUESTED": {
				request = decision;
				approval = undefined;
				break;
			}
			case "UNAPPROVED": {
				if (approval !== undefined) {
					withdrawal = decision;
				}
				approval = undefined;
				break;
			}
			default: {
				break;
			}
		}
	}
	const approvalTime = Date.parse(approval?.submittedAt ?? "");
	const requestTime = Date.parse(request?.submittedAt ?? "");
	const ambiguous = rows.filter(
		({ time, decision }) =>
			!(time > mergeTime) &&
			(decision.dismissed === true ||
				decision.state === "DISMISSED" ||
				!Number.isFinite(time) ||
				time === mergeTime ||
				simultaneous
					.get(time)
					?.some(
						(row) =>
							row.decision.state !== decision.state &&
							["APPROVED", "CHANGES_REQUESTED", "DISMISSED", "UNAPPROVED"].includes(
								row.decision.state,
							),
					) === true),
	);
	const possibleRequest = ambiguous.some(
		({ decision, time }) =>
			(decision.state === "CHANGES_REQUESTED" || decision.state === "DISMISSED") &&
			couldAffect(time, approvalTime),
	);
	const requestMayBeLifted = ambiguous.some(
		({ decision, time }) =>
			(decision.state === "APPROVED" || decision.state === "DISMISSED") &&
			couldAffect(time, requestTime),
	);
	const approvalUnknown = ambiguous.some(
		({ decision, time }) =>
			["APPROVED", "DISMISSED", "CHANGES_REQUESTED", "UNAPPROVED"].includes(decision.state) &&
			couldAffect(time, approvalTime),
	);
	return {
		approval: approvalUnknown ? undefined : approval,
		request: requestMayBeLifted ? undefined : request,
		possibleRequest: possibleRequest || (request !== undefined && requestMayBeLifted),
		approvalUnknown,
		withdrawal,
	};
}

export default async function review(): Promise<Result> {
	const pr = work.as("scm.pull_request");
	const { state, mergedAt, merged_by, author, pr_url } = pr.record;
	if (state !== "MERGED") {
		return {
			outcome: "DOES_NOT_APPLY",
			reason: "The change has not merged.",
			evidence: [pr.evidence("state")],
		};
	}
	const mergeTime = Date.parse(mergedAt ?? "");
	const reviews = await pr.reviews();
	const { decisions, complete } = reviews;
	const historyComplete =
		"decisionHistoryComplete" in reviews && reviews.decisionHistoryComplete === true;
	if (
		(merged_by ?? "") === "" ||
		(author ?? "") === "" ||
		!Number.isFinite(mergeTime) ||
		!complete
	) {
		throw new Error(
			"The capture does not establish the author, merger, merge time, and review decisions.",
		);
	}

	const merge = [pr.evidence("merged_at"), pr.evidence("merged_by")];
	const people = Map.groupBy(
		decisions.filter((d) => d.author !== author && !d.bot),
		(d) => d.author,
	);
	const gitlab = /\/-\/merge_requests\/\d+(?:[/?#]|$)/u.test(pr_url);
	const states = [...people].map(([reviewer, rows]) => ({
		reviewer,
		// GitLab only records a dismissal for an approval, while GitHub can omit the original state.
		...standing(
			rows.map((decision) =>
				gitlab && decision.state === "DISMISSED"
					? { ...decision, state: "APPROVED", dismissed: true }
					: decision,
			),
			mergeTime,
		),
	}));
	const blocked = states.find((s) => s.reviewer !== undefined && s.request !== undefined);
	if (blocked?.request !== undefined && blocked.reviewer !== undefined) {
		return {
			outcome: "NOT_MET",
			reason: "A request for changes still stood at the merge.",
			problems: [
				{
					what: `The change merged while ${blocked.reviewer}’s request for changes still stood.`,
					why: "The review record shows no approval by that reviewer after they requested changes and before the merge.",
					severity: "MAJOR",
					evidence: [blocked.request.evidence, ...merge],
					next: "Ask the reviewer to approve the reworked change before merging.",
				},
			],
		};
	}
	const approved = states.find(
		(s) => s.reviewer !== undefined && s.approval !== undefined,
	)?.approval;
	const possibleRequest = states.some(
		(s) => s.possibleRequest || (s.reviewer === undefined && s.request !== undefined),
	);
	if (approved && !possibleRequest) {
		return {
			outcome: "MET",
			reason: "Another person’s approval stood at the merge.",
			evidence: [approved.evidence, ...merge],
		};
	}
	if (
		possibleRequest ||
		!historyComplete ||
		states.some((s) => s.approvalUnknown || s.approval !== undefined)
	) {
		return {
			outcome: "COULD_NOT_DETERMINE",
			reason: "The captured decisions do not settle the review state at the merge.",
			open: [
				{
					question: "Did another person’s approval stand without a request for changes?",
					settledBy: "Dated review decisions and withdrawals through the merge.",
				},
			],
			evidence: [...decisions.map((d) => d.evidence), ...merge],
		};
	}
	const withdrawal = states.find(
		(s) => s.reviewer !== undefined && s.withdrawal !== undefined,
	)?.withdrawal;
	return {
		outcome: "NOT_MET",
		reason: "The change merged without another person’s approval.",
		problems: [
			{
				what: "No approval by another person stood at the merge.",
				why: "Approval gives another person a chance to check the work before it lands.",
				severity: withdrawal ? "MAJOR" : "MINOR",
				missing: "An approval by another person before the merge.",
				evidence: [
					...(withdrawal ? [withdrawal.evidence] : decisions.map((d) => d.evidence)),
					...merge,
				],
			},
		],
	};
}
