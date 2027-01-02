import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";

export function ReviewSettingsSkeleton() {
	return (
		<LoadingRegion label="Loading review settings…">
			<div className="space-y-8">
				{["status", "timing", "coverage"].map((section) => (
					<div key={section} className="space-y-4">
						<div className="space-y-2">
							<Skeleton className="h-6 w-48" />
							<Skeleton className="h-4 w-full max-w-lg" />
						</div>
						{["first", "second"].map((row) => (
							<Skeleton key={`${section}-${row}`} className="h-10 w-full" />
						))}
					</div>
				))}
			</div>
		</LoadingRegion>
	);
}
