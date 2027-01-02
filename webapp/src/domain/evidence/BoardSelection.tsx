import type { ReactNode } from "react";
import type { EvidenceSection } from "@/api/types.gen";
import type { CitationViews } from "@/domain/integrations/contract/views";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { hasText } from "@/lib/text";

export function BoardSelection({
	piece,
	Selection,
	annotation,
}: {
	annotation?: ReactNode;
	piece: EvidenceSection;
	Selection: NonNullable<CitationViews["Selection"]>;
}) {
	const { source, nodes, selectedId } = piece;
	if (!isAvailableReference(source)) {
		return null;
	}
	const entries = nodes.flatMap(({ element, ...node }) =>
		isAvailableReference(element) && element.origin.sourceKey === source.origin.sourceKey
			? [{ ...node, element }]
			: [],
	);
	const byId = new Map(entries.map((node) => [node.element.id, node]));
	const section = entries.find(
		(node) => node.element.kind === "section" && !hasText(node.parentId),
	);
	if (!section || !byId.has(selectedId) || byId.size !== entries.length) {
		return (
			<>
				<p>This board selection isn’t available.</p>
				{annotation}
			</>
		);
	}
	return (
		<Selection byId={byId} section={section} selectedId={selectedId} annotation={annotation} />
	);
}
