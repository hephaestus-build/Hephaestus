import type { GitLabDetail } from "@/api/types.gen";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { firstNonBlank, hasText } from "@/lib/text";

/** The parts of the side column. Each is empty or undefined when the tool did not report it. */
export function sidebarParts(detail: GitLabDetail) {
	const { work, checkRuns, headSha, testReport } = detail;
	const request = work.type === "PULL_REQUEST" && isAvailableReference(work.reference);
	const reviewers = [];
	for (const { user, state } of request ? (work.reviewers ?? []) : []) {
		if (isAvailableReference(user.reference)) {
			reviewers.push({ ...user, reference: user.reference, verdict: state });
		}
	}
	const assignees = [];
	for (const user of isAvailableReference(work.reference) ? (detail.assignees ?? []) : []) {
		if (isAvailableReference(user.reference)) {
			assignees.push({ ...user, reference: user.reference });
		}
	}
	const labels = [];
	for (const { id, reference, color } of isAvailableReference(work.reference)
		? detail.labels
		: []) {
		const name = isAvailableReference(reference)
			? firstNonBlank(reference.title, reference.nativeLabel)
			: undefined;
		if (hasText(name)) {
			labels.push({ id, name, color });
		}
	}
	return {
		assignees,
		reviewers,
		labels,
		milestone: isAvailableReference(work.reference) ? detail.milestone : undefined,
		jobs: request ? checkRuns : undefined,
		latestCommit: request && hasText(headSha) && headSha !== checkRuns?.sha ? headSha : undefined,
		report: request && testReport?.sha === headSha ? testReport : undefined,
	};
}
