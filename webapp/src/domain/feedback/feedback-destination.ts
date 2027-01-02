import type { ItemRef, ReviewFeedback } from "@/api/types.gen";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";
import { FEEDBACK_DESTINATION_DEFS } from "@/domain/feedback/feedback-destination-defs";
import { toolByProvider } from "@/domain/integrations/tools";
import { sourceTool } from "@/domain/items/item-kinds";
import { mention, sentence } from "@/domain/items/phrasing";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";

/** A destination as an open value: a newer server can send one that this build does not know. */
type Destination = string;

/** The words for a destination. A comment on the work names the tool that holds the work. */
export function destinationDef(
	destination: Destination,
	provider: string | null | undefined,
): StatusDef {
	const tool = onWork(destination, provider);
	return tool === undefined
		? definitionFor(FEEDBACK_DESTINATION_DEFS, destination)
		: {
				...FEEDBACK_DESTINATION_DEFS.ON_WORK,
				label: `On ${tool.name}`,
				icon: tool.mark,
				description: `A comment on the work at ${tool.name}.`,
			};
}

function onWork(destination: Destination, provider: string | null | undefined) {
	return destination === "ON_WORK" && provider != null ? toolByProvider.get(provider) : undefined;
}

/** {@link destinationDef} for one piece of feedback. The kind names the tool also of hidden work. */
export function feedbackDestinationDef({
	destination,
	item,
}: Pick<ReviewFeedback, "destination" | "item">): StatusDef {
	return destinationDef(destination, item === null ? undefined : sourceTool(item.kind));
}

export function destinationSentence(destination: Destination, item: ItemRef | null) {
	switch (destination) {
		case "ON_WORK": {
			if (item !== null && isVisibleReference(item.reference)) {
				return sentence("Comment on", item.reference.noun.one, mention(item.reference, "placed"));
			}
			const tool = onWork(destination, item === null ? undefined : sourceTool(item.kind));
			return sentence(tool === undefined ? "Comment on the work" : `Comment on ${tool.name}`);
		}
		case "CONVERSATION": {
			return sentence("For their conversation with Hephaestus");
		}
		case "PRACTICE_PAGE": {
			return sentence("Card on their practice pages");
		}
		default: {
			return sentence("Unknown destination");
		}
	}
}
