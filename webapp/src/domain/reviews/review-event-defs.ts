import { itemKindNoun } from "@/domain/items/item-kinds";
import type { WorkOption } from "@/domain/items/work-options";

/**
 * What the reader does, or what happens to their work, when an item event starts a review: the
 * end of "Hephaestus reviews your work when …".
 */
const PHRASES: Record<string, (options: readonly WorkOption[]) => string> = {
	"pull_request.opened": (options) => `you open a ${itemKindNoun("pull_request", 1, options)}`,
	"pull_request.ready_for_review": (options) =>
		`you mark a ${itemKindNoun("pull_request", 1, options)} ready for review`,
	"pull_request.new_version": (options) =>
		`you push new commits to a ${itemKindNoun("pull_request", 1, options)}`,
	"pull_request.merged": (options) =>
		`a ${itemKindNoun("pull_request", 1, options)} of yours is merged`,
	"pull_request.review_submitted": () => "you submit a review",
	"issue.opened": () => "you open an issue",
	"issue.new_version": () => "you update an issue",
	"issue.closed": () => "an issue of yours is closed",
	"thread.settled": (options) =>
		`a ${itemKindNoun("thread", 1, options)} you took part in goes quiet`,
	"document.published": () => "you publish a document",
	"document.new_version": () => "you update a document",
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
						option.events
							.filter(
								({ key }) =>
									option.practiceKind !== undefined && `${option.practiceKind}.${key}` === event,
							)
							.map(({ label }) => label),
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
