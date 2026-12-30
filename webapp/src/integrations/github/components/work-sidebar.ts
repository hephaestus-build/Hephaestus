import type { GitHubDetail } from "@/api/types.gen";
import type { GitHubReviewer } from "@/integrations/github/items/pull-request/MergeBox";
import { address } from "@/lib/external-address";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank, hasText } from "@/lib/text";
import type { GitHubTag } from "./RepositoryLabel";

export function reviewersOf({ type, reviewers, requestedTeams }: GitHubDetail["work"]) {
	const people: GitHubReviewer[] = [];
	if (type !== "PULL_REQUEST") {
		return people;
	}
	for (const {
		user: { reference, login },
		state,
	} of reviewers ?? []) {
		if (isAvailableReference(reference)) {
			people.push({
				actor: {
					kind: "person",
					login,
					name: reference.title,
					avatar: address(reference.avatarUrl)?.href,
				},
				href: reference.url,
				state,
			});
		}
	}
	for (const { reference } of requestedTeams ?? []) {
		if (!isAvailableReference(reference)) {
			continue;
		}
		const login = firstNonBlank(reference.nativeLabel, reference.title);
		if (login !== undefined) {
			people.push({
				actor: {
					kind: "team",
					login,
					name: reference.title,
					avatar: address(reference.avatarUrl)?.href,
				},
				href: reference.url,
				state: "REQUESTED",
			});
		}
	}
	return people;
}

/** The parts of the side column. Undefined when the tool reported none of them. */
export function sidebarParts(detail: GitHubDetail) {
	const { work, headSha } = detail;
	const people = reviewersOf(work);
	const labels: (GitHubTag & { id: number })[] = [];
	for (const { id, reference, color } of detail.labels) {
		const name = isAvailableReference(reference)
			? firstNonBlank(reference.title, reference.nativeLabel)
			: undefined;
		if (hasText(name)) {
			labels.push({ id, name, color });
		}
	}
	const snapshot = work.type === "PULL_REQUEST" ? detail.checkRuns : undefined;
	const latestCommit =
		work.type === "PULL_REQUEST" && headSha !== snapshot?.sha ? headSha : undefined;
	if (
		!isAvailableReference(work.reference) ||
		(people.length === 0 && labels.length === 0 && !snapshot && latestCommit === undefined)
	) {
		return;
	}
	return { people, labels, snapshot, latestCommit };
}
