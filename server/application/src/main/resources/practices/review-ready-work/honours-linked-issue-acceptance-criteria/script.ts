import { definePracticeScript } from "@hephaestus/practice-scripts";
import {
	branchIssueReferences,
	checkableItems,
	issueReferences,
	scm,
} from "@hephaestus/practice-scripts/scm";

function acFacts(body: string): { heading: boolean; boxes: number } {
	return { heading: OUTCOME_HEADING.test(body), boxes: checkableItems(body).length };
}

export default definePracticeScript({
	meta: {},
	async run(ctx) {
		const work = scm(ctx, "scm.pull_request");
		const title = work.item.title ?? "";
		const body = work.item.body ?? "";
		const branch = work.item.source_branch;

		const closingRefs = [
			...new Set([
				...issueReferences(`${title}\n${body}`).closing,
				...issueReferences(`${title}\n${body}`).urls,
			]),
		].map((number) => `#${number}`);
		const hasClosingRef = closingRefs.length > 0;
		const branchRefs = branchIssueReferences(branch).map((number) => `#${number}`);
		const hasBranchRef = branchRefs.length > 0;

		const capture = await work.linkedIssues();
		const linked = capture?.items ?? null;
		const readable = linked?.filter((i) => i.leftOut !== true) ?? [];
		const leftOut = (linked?.length ?? 0) - readable.length;
		const linkedIssueBodyPresent = readable.some((i) => i.body.trim().length > 0);
		let acHeading = false;
		let acBoxes = 0;
		for (const i of readable) {
			const f = acFacts(i.body.trim());
			acHeading ||= f.heading;
			acBoxes += f.boxes;
		}
		const hasCheckableAcBlock = acHeading || acBoxes > 0;

		const directions: string[] = [];
		if (hasClosingRef) {
			directions.push(
				`Issue-reference syntax candidate(s) from title/body: ${closingRefs.join(", ")}.`,
				"Inspect the exact mention in context, including templates/examples, before establishing that the author claims to close this issue. Only then map those criteria to the change.",
			);
		} else if (hasBranchRef) {
			directions.push(
				`Branch name encodes a possible issue number (${branchRefs.join(", ")}) but no closing keyword/URL was found in title/body.`,
				"Treat this as a traceability candidate, not a closing claim: confirm it maps to a tracked issue before mapping any acceptance criteria.",
			);
		} else {
			directions.push(
				`No closing reference, issue URL, or branch-encoded number found in title/body/branch — confirm there is genuinely no linked tracker issue before concluding there are no acceptance criteria to honour.`,
			);
		}

		if (linked === null) {
			directions.push(
				`No linked_work_items.json was projected into context — the linked issue's body and its acceptance-criteria block are NOT visible here, so this practice cannot be assessed from the diff alone.`,
			);
		} else if (linkedIssueBodyPresent) {
			directions.push(
				`Candidate issue facts${leftOut > 0 ? " of the issue(s) that may be read" : ""}: bodyPresent=true, acceptanceCriteriaBlockPresent=${hasCheckableAcBlock} (heading=${acHeading}, checkboxes=${acBoxes}) — these are text facts, not applicability.`,
				"Confirm an authored closing claim in the original mention context before mapping criteria to done or deferred.",
			);
		} else if (readable.length > 0 || leftOut === 0) {
			directions.push(
				`Linked-issue context exists but ${leftOut > 0 ? "no issue that may be read carries a body" : "carries no issue body"} — there is no quotable acceptance-criteria text to map the change against.`,
			);
		}
		if (leftOut > 0) {
			directions.push(
				`${leftOut} linked issue(s) may not be read: their text was left out of the capture. Whether they state acceptance criteria is unknown; do not say that they have none.`,
			);
		}

		return ctx.review({
			leads: [],
			facts: {
				issueReferenceSyntaxCandidateCount: closingRefs.length,
				hasIssueReferenceSyntaxCandidate: hasClosingRef ? 1 : 0,
				branchRefCount: branchRefs.length,
				hasBranchRef: hasBranchRef ? 1 : 0,
				linkedItemsFilePresent: linked === null ? 0 : 1,
				linkedIssueCount: linked?.length ?? 0,
				// With a left-out issue, only a found body or criteria block is a fact.
				...(leftOut === 0 || linkedIssueBodyPresent
					? { linkedIssueBodyPresent: linkedIssueBodyPresent ? 1 : 0 }
					: {}),
				...(leftOut === 0 || hasCheckableAcBlock
					? {
							acceptanceCriteriaBlockPresent: hasCheckableAcBlock ? 1 : 0,
							acceptanceCriteriaCheckboxes: acBoxes,
						}
					: {}),
				...(leftOut > 0 ? { leftOutLinkedIssues: leftOut } : {}),
			},
			directions,
		});
	},
});

/** A heading under which an issue states what "done" means without a task list. */
const OUTCOME_HEADING =
	/^\s*#+\s*(?:acceptance criteria|definition of done|dod\b|done when|expected (?:outcome|result|behaviou?r)|given\b)/imu;
