import {
	defineWorkflow,
	type ReviewOptions,
	type ReviewLead,
	type WorkflowContext,
} from "@hephaestus/practice-scripts";
import {
	branchIssueReferences,
	checkableItems,
	issueReferences,
	scm,
	subIssueRollup,
} from "@hephaestus/practice-scripts/scm";

const REVIEW_LEAD_LIMIT = 200;

export const LABELS = {
	"checkable-outcome":
		"A linked issue with a task list, an outcome heading or a positive sub-issue count.",
	"no-checkable-outcome":
		"A linked issue with no task list, no outcome heading and a sub-issue count of zero.",
	"no-task-list-or-outcome-heading":
		"A linked issue with no task list, no outcome heading, and no count that shows it has no sub-issues.",
	"text-left-out":
		"A linked issue that Hephaestus may not read, so whether it states an outcome is unknown.",
};
type OutcomeKind = keyof typeof LABELS;

function howLinked(
	number: number,
	closing: ReadonlySet<number>,
	named: ReadonlySet<number>,
): string {
	if (closing.has(number)) {
		return "named with a closing keyword in the body";
	}
	return named.has(number)
		? "named by the title, body or branch"
		: "linked through a commit or another item";
}

export default defineWorkflow(async (ctx) => {
	const options = await ctx.read<ReviewOptions>("read-change", async (from) => {
		const work = scm(from, "scm.pull_request");
		if (!reviewsMergedWork(ctx)) {
			return {
				leads: [],
				directions: [
					"The pull request is not merged. This practice reviews the merge, so it has nothing to check yet.",
				],
			};
		}
		const { item: record } = work;
		const body = record.body ?? "";
		const capture = await work.linkedIssues();
		const otherRepositories = capture?.otherRepositories ?? [];
		const titleRefs = issueReferences(work.item.title ?? "", work.item);
		const bodyRefs = issueReferences(body, work.item);
		const closing = new Set(bodyRefs.closing);
		const named = new Set([
			...titleRefs.mentioned,
			...titleRefs.urls,
			...bodyRefs.mentioned,
			...bodyRefs.urls,
			...branchIssueReferences(record.source_branch),
		]);
		const captured = capture?.items ?? null;
		const linked = captured ?? [];
		const leads: ReviewLead[] = [];
		let untickedItems = 0;
		for (const item of linked) {
			const items = checkableItems(item.body);
			const ticked = items.filter((i) => i.checked).length;
			const heading = OUTCOME_HEADING.test(item.body);
			const rollup = subIssueRollup({
				sub_issues_total: item.subIssuesTotal,
				sub_issues_completed: item.subIssuesCompleted,
				sub_issues_source: item.subIssuesSource,
			});
			const subIssues = rollup.total;
			const checkable = items.length > 0 || heading || (subIssues ?? 0) > 0;
			let kind: OutcomeKind = checkable ? "checkable-outcome" : "no-checkable-outcome";
			if (subIssues === undefined || (item.subIssuesSource === "children" && subIssues === 0)) {
				kind = checkable ? kind : "no-task-list-or-outcome-heading";
			}
			if (item.leftOut === true && !checkable) {
				kind = "text-left-out";
			}
			if (checkable) {
				untickedItems += items.length - ticked;
			}
			const how =
				item.how === "closesOnMerge"
					? "a provider closing candidate"
					: howLinked(item.number, closing, named);
			leads.push({
				at: { record: `linked_work_items/${String(item.number)}.md` },
				label: LABELS[kind],
				facts: {
					number: item.number,
					how,
					...(item.leftOut === true
						? {}
						: {
								taskItems: items.length,
								ticked,
								unticked: items.length - ticked,
								outcomeHeading: heading,
							}),
					...(subIssues === undefined ? {} : { subIssuesTotal: subIssues }),
					...(rollup.completed === undefined ? {} : { subIssuesCompleted: rollup.completed }),
					subIssuesSource: item.subIssuesSource ?? "",
					state: item.state ?? "",
				},
			});
		}
		const candidates = leads.filter((lead) => lead.label === LABELS["checkable-outcome"]);
		const leftOut = linked.filter((item) => item.leftOut === true).length;
		const directions: string[] = [];
		if (captured === null) {
			directions.push(
				"linked_work_items.json was not captured: a collection gap, not a change without a linked issue.",
			);
		} else if (linked.length === 0) {
			if (otherRepositories.length === 0) {
				directions.push(
					"The capture holds no linked issue; there is no stated outcome to confirm.",
				);
			}
		} else if (candidates.length === 0) {
			if (linked.length > leftOut) {
				directions.push(
					`No captured linked issue${leftOut > 0 ? " that may be read" : ""} carries a task list, an acceptance or Definition-of-Done heading or a positive captured sub-issue count; a rollup the provider does not report says nothing about sub-issues.`,
				);
			}
		} else {
			directions.push(
				`${String(candidates.length)} captured linked issue(s) state a checkable outcome. Each is a candidate: the criteria decide which of them this change implements, from the provider's closing link and the author's own words; a mention alone asks nothing of it.`,
				"For an issue it implements, assess confirmation in the captured record: its items ticked as captured, or the description or a closing comment naming which items are done and where the rest moves.",
				"Work delivered in the diff but neither ticked nor named is unconfirmed. A confirmation captured after the merge counts; when it was written is unknown unless independently dated evidence establishes it.",
			);
		}
		if (leftOut > 0) {
			directions.push(
				`${String(leftOut)} linked issue(s) may not be read: their text was left out of the capture. Whether they state an outcome, a task list or acceptance criteria is unknown; do not say that they have none.`,
			);
		}
		if (leads.some((lead) => lead.facts?.subIssuesSource === "children")) {
			directions.push(
				"subIssuesSource=children counts only the child issues stored at capture. That mirror may omit other children, so all of them closed does not show that the whole hierarchy is complete.",
			);
		}
		if (otherRepositories.length > 0) {
			leads.push(
				...otherRepositories.map((link) => {
					const matches = (entry: { reference: string }) =>
						entry.reference.toLowerCase() === link.reference.toLowerCase();
					let place = "linked_work_items.json";
					if (titleRefs.elsewhere.some(matches)) {
						place = "metadata.json";
					} else if (bodyRefs.elsewhere.some(matches)) {
						place = "description.md";
					}
					return {
						at: { record: place },
						label: `Hephaestus did not read ${link.reference}.`,
						facts: { closing: link.closing },
					};
				}),
			);
			directions.unshift(
				"First check whether the practice applies. Look for a revert, bot release notes, quotations, code or examples. Choose Met if the work itself proves the criterion. If you need the unread issue, submit NO_ACCESS. Never choose Not met for what you could not read.",
				...otherRepositories
					.slice(0, Math.max(0, 9 - directions.length))
					.map((link) => `Hephaestus did not read ${link.reference}.`),
			);
		}
		return {
			leads: leads.slice(0, REVIEW_LEAD_LIMIT),
			limitations:
				leads.length > REVIEW_LEAD_LIMIT
					? [
							{
								what: "linked issue leads",
								count: leads.length - REVIEW_LEAD_LIMIT,
								reason: "selection",
							},
						]
					: [],
			facts: {
				linkedItems: linked.length,
				checkableItems: candidates.length,
				untickedItems,
				...(leftOut > 0 ? { leftOutLinkedIssues: leftOut } : {}),
			},
			directions: directions.slice(0, 10),
		};
	});
	await ctx.each(ctx.assignments, async (assignment) => {
		await ctx.review("check-practice", assignment, options);
	});
});

/**
 * Whether a practice that only the merge moment brings into a review reads a merged pull request:
 * at that event, or when the review state that the review recorded is MERGED.
 */
function reviewsMergedWork(review: WorkflowContext): boolean {
	return review.event?.name === "scm.pull_request.merged" || review.event?.state.state === "MERGED";
}

/** A heading under which an issue states what "done" means without a task list. */
const OUTCOME_HEADING =
	/^\s*#+\s*(?:acceptance criteria|definition of done|dod\b|done when|expected (?:outcome|result|behaviou?r)|given\b)/imu;
