import { Suspense, type ReactNode } from "react";
import type { WorkItem, SourceActivity, VisibleReference } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import type { ItemLinks, NativeWorkProps } from "@/integrations/define-integration";
import { ItemReference } from "@/integrations/items/ItemReference";
import { useWorkReference } from "@/integrations/items/work-reference";
import type { WorkViewer } from "@/integrations/levels/work-viewer";
import { useArtwork } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";

export interface WorkRowProps extends Pick<ItemLinks, "itemLink" | "personLink" | "placeLink"> {
	item: WorkItem | SourceActivity | VisibleReference;
	viewer: WorkViewer;
	hidePlace?: boolean;
	aside?: ReactNode;
}

function Summary({ item, itemLink, size, ...props }: WorkRowProps & Pick<NativeWorkProps, "size">) {
	const activity = "occurrences" in item ? item : undefined;
	const work = "isDraft" in item ? item : activity?.scm?.work;
	const original = "reference" in item ? item.reference : item;
	const reference = useWorkReference(
		work ? { ...work, reference: original } : { reference: original },
	);
	const artwork = useArtwork(
		isAvailableReference(reference) ? reference.origin.provider : undefined,
	);
	const View = artwork?.workSummary;
	const Source = artwork?.sourceSummary;
	if (!isAvailableReference(reference)) {
		return <ItemReference to={reference} interactive={false} />;
	}
	const id = activity?.itemId ?? reference.itemId;
	const link = hasText(id) ? itemLink?.(id) : undefined;
	const fallback = (
		<InlineLink render={link} tone="inherit">
			<ItemReference to={reference} level="named" interactive={false} />
		</InlineLink>
	);
	const shared = { ...props, reference, link, size };
	let summary = fallback;
	if (work && View) {
		summary = <View {...shared} item={work} />;
	} else if (Source) {
		summary = <Source {...shared} activity={activity} />;
	}
	return <Suspense fallback={fallback}>{summary}</Suspense>;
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
