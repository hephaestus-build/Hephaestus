import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { useSpinDelay } from "@/lib/use-spin-delay";

/**
 * GitHub setup instructions and the button that opens the installation page. The stand-in shows
 * only after a second. The provider options usually arrive sooner, and a stand-in that shows and
 * goes at once reads as a fault. A caller mounts it only while the read is on its way, so it has no
 * minimum time to hold. `ssr: false`, or a stand-in that mounts with the read in flight shows at once.
 */
export function InstallActionSkeleton() {
	const shown = useSpinDelay(true, { delay: 1000, minDuration: 0, ssr: false });
	if (!shown) {
		return null;
	}
	return (
		<LoadingRegion label="Loading the GitHub App link…">
			<div className="space-y-6">
				<div className="space-y-2">
					<Skeleton className="h-5 w-3/4" />
					<Skeleton className="h-5 w-1/2" />
					<Skeleton className="h-5 w-full" />
				</div>
				<Skeleton className="h-9 w-48 max-w-full" />
			</div>
		</LoadingRegion>
	);
}
