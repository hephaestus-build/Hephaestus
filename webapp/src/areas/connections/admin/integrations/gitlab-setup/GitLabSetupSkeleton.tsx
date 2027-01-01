import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { useSpinDelay } from "@/lib/use-spin-delay";

/**
 * The server comes from the instance, so the first step stands in until the server answers. The
 * stand-in shows only after a second: the answer usually arrives sooner, and a stand-in that shows
 * and goes at once reads as a fault.
 */
export function GitLabSetupSkeleton() {
	const shown = useSpinDelay(true, { delay: 1000, minDuration: 0, ssr: false });
	if (!shown) {
		return null;
	}
	return (
		<LoadingRegion label="Loading the GitLab setup…">
			<div className="space-y-4">
				<div className="flex items-center gap-2">
					{[0, 1, 2].map((index) => (
						<div key={index} className="flex items-center gap-2">
							<Skeleton className="size-6 rounded-full" />
							<Skeleton className="hidden h-5 w-16 sm:block" />
							{index < 2 && <Skeleton className="h-px w-6 sm:w-8" />}
						</div>
					))}
				</div>
				<div className="flex flex-col gap-2">
					<Skeleton className="h-5 w-24" />
					<Skeleton className="h-9 w-full" />
					<Skeleton className="h-10 w-full" />
				</div>
				<Skeleton className="ms-auto h-9 w-16" />
			</div>
		</LoadingRegion>
	);
}
