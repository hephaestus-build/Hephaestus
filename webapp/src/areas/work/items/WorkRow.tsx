import { Suspense, type ReactNode } from "react";
import type { WorkItem } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import type { ItemLinks, NativeWorkProps } from "@/integrations/define-integration";
import { ItemReference } from "@/integrations/items/ItemReference";
import { useWorkReference } from "@/integrations/items/work-reference";
import type { WorkViewer } from "@/integrations/levels/work-viewer";
import { useArtwork } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";

export interface WorkRowProps extends Pick<ItemLinks, "itemLink" | "personLink" | "placeLink"> {
	item: WorkItem;
	viewer: WorkViewer;
	hidePlace?: boolean;
	aside?: ReactNode;
}

function Summary({ item, itemLink, size, ...props }: WorkRowProps & Pick<NativeWorkProps, "size">) {
	const reference = useWorkReference(item);
	const View = useArtwork(
		isAvailableReference(reference) ? reference.origin.provider : undefined,
	)?.workSummary;
	if (!isAvailableReference(reference)) {
		return <ItemReference to={reference} interactive={false} />;
	}
	const link = hasText(reference.itemId) ? itemLink?.(reference.itemId) : undefined;
	const fallback = (
		<InlineLink render={link} tone="inherit">
			<ItemReference to={reference} level="named" interactive={false} />
		</InlineLink>
	);
	return View ? (
		<Suspense fallback={fallback}>
			<View {...props} item={item} reference={reference} link={link} size={size} />
		</Suspense>
	) : (
		fallback
	);
}

export function WorkRow(props: WorkRowProps) {
	return <Summary {...props} size="row" />;
}

export function WorkReference(props: Omit<WorkRowProps, "aside">) {
	return <Summary {...props} size="reference" />;
}

export function WorkCard(props: WorkRowProps) {
	return <Summary {...props} size="card" />;
}
