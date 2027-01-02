import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { usePendingSpinner } from "@/lib/use-pending-spinner";

export interface PreviewPendingProps {
	/** The name of the item, as its reference shows it. */
	label: string;
}

/**
 * The preview of an item while its code loads. The name of the item answers the press at once. A
 * load of more than a second also shows the shape of the card, so the reader sees that more comes.
 */
export function PreviewPending({ label }: PreviewPendingProps) {
	const slow = usePendingSpinner(true);
	return (
		<div data-agent-hidden className="grid min-w-0 gap-2">
			<bdi className="wrap-anywhere">{label}</bdi>
			{slow && (
				<LoadingRegion label="Loading preview…">
					<Skeleton className="h-4 w-full" />
					<Skeleton className="h-4 w-2/3" />
				</LoadingRegion>
			)}
		</div>
	);
}
