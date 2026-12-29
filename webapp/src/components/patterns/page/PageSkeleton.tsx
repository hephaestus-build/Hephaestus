import { LoadingRegion } from "@/components/ui/loading-region";

import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Skeleton } from "@/components/ui/skeleton";

/**
 * A page whose content is not known yet: the `PageHeader` title and description, then one section.
 * For a route that guards every page under it, so it cannot mirror a single page more closely.
 */
export function PageSkeleton() {
	return (
		<PageLayout>
			<LoadingRegion label="Loading page…">
				<PageHeaderSkeleton />
				<div className="space-y-3" aria-hidden>
					<Skeleton className="h-7 w-48 max-w-full" />
					<Skeleton className="h-4 w-full" />
					<Skeleton className="h-4 w-full" />
					<Skeleton className="h-4 w-3/4" />
				</div>
			</LoadingRegion>
		</PageLayout>
	);
}

/** Match the title and one line of guidance while the page name is unknown. */
export function PageHeaderSkeleton() {
	return (
		<div className="@container/page-header space-y-1.5" aria-hidden>
			<Skeleton className="h-7 w-56 max-w-full @xl/page-header:h-8" />
			<Skeleton className="h-5 w-full max-w-2xl" />
		</div>
	);
}
