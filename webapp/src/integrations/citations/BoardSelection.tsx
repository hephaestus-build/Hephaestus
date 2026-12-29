import { cn } from "cn";
import { isAvailableReference } from "@/lib/item-reference";

import type { EvidenceSection } from "@/api/types.gen";
import { JamCanvas, JamSection } from "@/integrations/figma/items/board/FigJam";
import { BoardEntry } from "@/integrations/figma/items/board/Preview";
import { ItemReference } from "@/integrations/items/ItemReference";
import { firstNonBlank, hasText } from "@/lib/text";

/** The selection records relationships and order. The editor does not supply canvas coordinates. */
export function BoardSelection({ piece }: { piece: EvidenceSection }) {
	const { source, nodes, selectedId } = piece;
	if (!isAvailableReference(source) || source.origin.provider !== "FIGMA") {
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
		return <p>This board selection isn’t available.</p>;
	}
	function label(id: string | undefined) {
		const entry = hasText(id) ? byId.get(id) : undefined;
		if (!entry) {
			return;
		}
		return hasText(entry.text) ? (
			<bdi>{entry.text}</bdi>
		) : (
			<ItemReference to={entry.element} level="named" interactive={false} />
		);
	}
	return (
		<JamCanvas>
			{section.element.id === selectedId && <strong>Cited section</strong>}
			<JamSection name={firstNonBlank(section.text)}>
				<ul className="grid min-w-0 grid-cols-[repeat(auto-fit,minmax(min(100%,13rem),1fr))] items-start gap-3">
					{entries.map(({ element, text, parentId, fromId, toId }) => {
						if (element.id === section.element.id) {
							return null;
						}
						const selected = element.id === selectedId;
						const parent = parentId !== section.element.id && label(parentId);
						const from = label(fromId);
						const to = label(toId);
						return (
							<li
								key={element.id}
								className={cn(
									"grid min-w-0 grid-cols-1 gap-1",
									selected && "rounded-md outline-2 outline-offset-4 outline-ring",
								)}
							>
								{selected && <strong>Cited element</strong>}
								{parent !== undefined && <span>In {parent}</span>}
								{from && <span>From {from}</span>}
								{hasText(text) ? (
									<BoardEntry kind={element.kind} text={text} register="native" />
								) : (
									<ItemReference to={element} level="named" interactive={false} />
								)}
								{to && <span>To {to}</span>}
							</li>
						);
					})}
				</ul>
			</JamSection>
		</JamCanvas>
	);
}
