import { createContext, lazy, Suspense, type ComponentProps, type ReactNode } from "react";
import type { ProviderReference, VisibleReference } from "@/api/types.gen";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { refKey } from "@/domain/items/item-reference";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";

export const PartOnly = createContext(false);
export const ReviewedItem = createContext<VisibleReference | undefined>(undefined);

export function sameItem(item: VisibleReference | undefined, source: ProviderReference) {
	return (
		item !== undefined &&
		isAvailableReference(source) &&
		source.origin.provider === item.origin.provider &&
		refKey(item) === refKey(source)
	);
}

export function Unavailable() {
	return <p className="text-sm text-muted-foreground">This evidence isn’t available.</p>;
}

/** The place of one piece of evidence while it loads. A finding that belongs to it stays readable. */
export function EvidenceLoading({ children }: { children?: ReactNode }) {
	return (
		<>
			<LoadingRegion label="Loading evidence…">
				<div className="grid gap-2">
					<Skeleton className="h-4 w-2/3" aria-hidden />
					<Skeleton className="h-16 w-full" aria-hidden />
				</div>
			</LoadingRegion>
			{children}
		</>
	);
}

const Frame = lazy(async () => {
	const { EvidenceExcerpt } = await import("./EvidenceFrame");
	return { default: EvidenceExcerpt };
});

/** `EvidenceExcerpt`, loaded with the first piece of evidence that a page shows. */
export function LazyEvidenceExcerpt(props: ComponentProps<typeof Frame>) {
	return (
		<Suspense fallback={<EvidenceLoading>{props.children}</EvidenceLoading>}>
			<Frame {...props} />
		</Suspense>
	);
}
