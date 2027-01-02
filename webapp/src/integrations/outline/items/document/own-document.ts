import { createElement, lazy } from "react";
import type { OutlineDocumentPage } from "@/api/types.gen";
import type { ItemParts, OwnItem } from "@/domain/integrations/contract/define-integration";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { contents, passageUnder } from "@/integrations/outline/components/passages";

const WorkPage = lazy(async () => {
	const page = await import("@/integrations/outline/components/WorkPage");
	return { default: page.WorkPage };
});

const DocumentPassage = lazy(async () => {
	const content = await import("@/integrations/outline/components/WorkContent");
	return { default: content.DocumentPassage };
});

const DocumentRevisions = lazy(async () => {
	const content = await import("@/integrations/outline/components/WorkContent");
	return { default: content.DocumentRevisions };
});

/** An Outline document as the page of the item shows it. */
export function ownDocument({ work, document }: OutlineDocumentPage): OwnItem {
	const { origin } = work.item.reference;
	const text = document.text ?? "";
	const revisions = document.revisions.filter(
		({ author }) =>
			isAvailableReference(author) &&
			author.origin.sourceKey === origin.sourceKey &&
			author.origin.provider === origin.provider,
	);
	return {
		...work,
		// "Revision history" lists these revisions with their comparison.
		history: document.history.filter(
			({ kind, occurredAt }) =>
				kind !== "REVISED" ||
				!revisions.some(({ createdAt }) => createdAt.getTime() === occurredAt.getTime()),
		),
		partLabel: (anchor) =>
			contents(text).find(({ words }) => anchor === `passage:${words}`)?.words ?? null,
		detail: (level) => ({
			historyDetails:
				revisions.length > 0
					? createElement(DocumentRevisions, { revisions, level, itemId: work.item.id })
					: undefined,
			renderItem: (parts: ItemParts) => createElement(WorkPage, { ...parts, detail: document }),
			// `passage:<heading>` is one heading and the text under it.
			renderPart(anchor: string, parts: ItemParts) {
				const blocks = anchor.startsWith("passage:")
					? passageUnder(text, anchor.slice("passage:".length))
					: undefined;
				return (
					blocks &&
					createElement(DocumentPassage, {
						blocks,
						level: parts.level,
						documentText: text,
						review: parts.review,
					})
				);
			},
		}),
	};
}
