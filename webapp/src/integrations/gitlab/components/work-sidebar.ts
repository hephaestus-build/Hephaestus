import type { GitLabDetail } from "@/api/types.gen";
import { isAvailableReference } from "@/lib/item-reference";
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
		reviewers,
		labels,
		jobs: request ? checkRuns : undefined,
		latestCommit: request && hasText(headSha) && headSha !== checkRuns?.sha ? headSha : undefined,
		report: request && testReport?.sha === headSha ? testReport : undefined,
	};
}

export function hasSidebar(detail: GitLabDetail) {
	const { reviewers, labels, jobs, latestCommit, report } = sidebarParts(detail);
	return (
		reviewers.length > 0 ||
		labels.length > 0 ||
		jobs !== undefined ||
		latestCommit !== undefined ||
		report !== undefined
	);
}
