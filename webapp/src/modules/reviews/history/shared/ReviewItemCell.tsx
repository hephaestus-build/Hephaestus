import type { ReactNode } from "react";
import type { ItemRef } from "@/api/types.gen";
import { TableCell } from "@/components/ui/table";
import { ItemReference } from "@/domain/items/ItemReference";

interface ReviewItemCellProps {
	item: ItemRef;
	/**
	 * `false` names the item as plain text, for a list whose row opens one thing: the review's
	 * level links the item to its provider.
	 */
	linked?: boolean;
	children?: ReactNode;
	/** Tags about this review of the work, on one line: its sequence ("Review 2") and "Requested". */
	tags?: ReactNode;
}

export function ReviewItemCell({ item, linked = true, children, tags }: ReviewItemCellProps) {
	return (
		<TableCell className="align-top whitespace-normal">
			<span className="flex min-w-0 flex-col items-start gap-1">
				<ItemReference to={item.reference} level="placed" interactive={linked} />
				{children}
				{/* A tag can draw nothing, and an empty line would still take its gap. */}
				{tags !== undefined && (
					<span className="flex flex-wrap items-center gap-1.5 empty:hidden">{tags}</span>
				)}
			</span>
		</TableCell>
	);
}
