import { Item, ItemGroup } from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";

const SKELETON_ROWS = 4;

/** The work log before it can draw: its code or its work is still on its way. */
export function WorkLogLoading() {
	return (
		<LoadingRegion label="Loading activity…">
			<div className="space-y-2">
				<Skeleton className="h-4 w-24" />
				<WorkLogRowsSkeleton rows={SKELETON_ROWS} />
			</div>
		</LoadingRegion>
	);
}

/** Rows in the shape of the log's own, while they load. */
export function WorkLogRowsSkeleton({ rows }: { rows: number }) {
	return (
		<ItemGroup render={<ul />} variant="outline" aria-hidden>
			{Array.from({ length: rows }, (_, index) => (
				<Item render={<li />} key={index} variant="row" size="sm" className="items-start">
					<Skeleton className="size-4 rounded-full" />
					<div className="flex-1 space-y-2">
						<Skeleton className="h-4 w-2/3" />
						<Skeleton className="h-3 w-1/4" />
					</div>
					<Skeleton className="h-4 w-20" />
				</Item>
			))}
		</ItemGroup>
	);
}
