import { itemKindNoun } from "@/domain/items/item-kinds";
import type { WorkOption } from "@/domain/items/work-options";

/**
 * What the reader does, or what happens to their work, when an item event starts a review: the
 * end of "Hephaestus reviews your work when …".
 */
const PHRASES: Record<string, (options: readonly WorkOption[]) => string> = {
	"change.opened": (options) => `you open a ${itemKindNoun("change", 1, options)}`,
	"change.ready_for_review": (options) =>
		`you mark a ${itemKindNoun("change", 1, options)} ready for review`,
	"change.new_version": (options) =>
		`you push new commits to a ${itemKindNoun("change", 1, options)}`,
	"change.merged": (options) => `a ${itemKindNoun("change", 1, options)} of yours is merged`,
	"review.submitted": () => "you submit a review",
	"issue.opened": () => "you open an issue",
	"issue.new_version": () => "you update an issue",
	"issue.closed": () => "an issue of yours is closed",
	"conversation.settled": (options) =>
		`a ${itemKindNoun("conversation", 1, options)} you took part in goes quiet`,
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
								({ practiceEvent }) =>
									option.practiceKind !== undefined &&
									practiceEvent !== undefined &&
									`${option.practiceKind}.${practiceEvent}` === event,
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
