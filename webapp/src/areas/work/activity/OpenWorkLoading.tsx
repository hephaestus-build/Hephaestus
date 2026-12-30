import { Section } from "@/components/patterns/page/Section";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";

import { WorkLogRowsSkeleton } from "./WorkLogLoading";

/** What waits for the reader, before its code or its read is in. */
export function NeedsYouLoading() {
	return (
		<Section size="lg" title="Needs your attention">
			<OpenWorkRowsLoading rows={2} />
		</Section>
	);
}

/** The open work, before its code or its read is in. */
export function OpenWorkLoading() {
	return (
		<>
			<NeedsYouLoading />
			<Section size="lg" title="Assigned issues">
				<OpenWorkRowsLoading rows={1} />
			</Section>
		</>
	);
}

/** A group's shape while open work loads: its header and a bordered list of rows. */
function OpenWorkRowsLoading({ rows }: { rows: number }) {
	return (
		<LoadingRegion label="Loading open work…">
			<div className="space-y-2">
				<Skeleton className="h-4 w-36" />
				<WorkLogRowsSkeleton rows={rows} />
			</div>
		</LoadingRegion>
	);
}
