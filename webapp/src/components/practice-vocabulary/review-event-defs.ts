import { ITEM_KIND, itemKindNoun } from "@/lib/item-kinds";
import type { WorkOption } from "@/lib/work-options";

/**
 * What the reader does, or what happens to their work, when an item event starts a review: the
 * end of "Hephaestus reviews your work when …".
 */
const PHRASES: Record<string, (options: readonly WorkOption[]) => string> = {
	"scm.pull_request.opened": (options) =>
		`you open a ${itemKindNoun(ITEM_KIND.pullRequest, 1, options)}`,
	"scm.pull_request.ready": (options) =>
		`you mark a ${itemKindNoun(ITEM_KIND.pullRequest, 1, options)} ready for review`,
	"scm.pull_request.synchronized": (options) =>
		`you push new commits to a ${itemKindNoun(ITEM_KIND.pullRequest, 1, options)}`,
	"scm.pull_request.merged": (options) =>
		`a ${itemKindNoun(ITEM_KIND.pullRequest, 1, options)} of yours is merged`,
	"scm.pull_request_review.submitted": () => "you submit a review",
	"scm.issue.opened": () => "you open an issue",
	"scm.issue.updated": () => "you update an issue",
	"scm.issue.closed": () => "an issue of yours is closed",
	"chat.thread.settled": (options) =>
		`a ${itemKindNoun(ITEM_KIND.thread, 1, options)} you took part in goes quiet`,
	"docs.document.published": () => "you publish a document",
	"docs.document.updated": () => "you update a document",
};

/** Unknown events keep their labels where the server supplied them. */
export function reviewEventPhrases(
	events: readonly string[],
	options: readonly WorkOption[],
): string[] {
	return [
		...new Set(
			events.map((event) => {
				const phrase = Object.hasOwn(PHRASES, event) ? PHRASES[event]?.(options) : undefined;
				if (phrase !== undefined) {
					return phrase;
				}
				const labels = new Set(
					options.flatMap((option) =>
						option.events.filter(({ key }) => key === event).map(({ label }) => label),
					),
				);
				const [label] = labels;
				return labels.size === 1 && label !== undefined
					? `the event “${label}” occurs`
					: "another configured event occurs";
			}),
		),
	];
}
