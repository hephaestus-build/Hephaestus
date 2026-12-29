import { LineTabsSkeleton } from "@/components/patterns/details/LineTabsRail";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";

export function ReviewReportSkeleton() {
	return (
		<LoadingRegion label="Loading report">
			<div className="flex flex-col gap-4">
				<div className="space-y-4 rounded-lg border p-4">
					<div className="grid grid-cols-2 gap-4 sm:grid-cols-3">
						{Array.from({ length: 2 }, (_, index) => (
							<Skeleton key={index} className="h-12 w-28 max-w-full" />
						))}
					</div>
					<div className="grid grid-cols-2 gap-4 border-t pt-4 sm:grid-cols-4 lg:grid-cols-6">
						{Array.from({ length: 9 }, (_, index) => (
							<Skeleton key={index} className="h-12 w-24 max-w-full" />
						))}
					</div>
				</div>
				<LineTabsSkeleton tabs={3} />
				<div className="space-y-2">
					{Array.from({ length: 5 }, (_, index) => (
						<Skeleton key={index} className="h-10 w-full" />
					))}
				</div>
			</div>
		</LoadingRegion>
	);
}
