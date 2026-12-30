import type { ReactNode } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import { Skeleton } from "@/components/ui/skeleton";
import { useSpinDelay } from "@/lib/use-spin-delay";

/**
 * The stand-ins show only after a second. The provider options usually arrive sooner, and a
 * stand-in that shows and goes at once reads as a fault. A caller mounts one only while the read is
 * on its way, so it has no minimum time to hold. `ssr: false`, or a stand-in that mounts with the
 * read in flight shows at once.
 */
function WhileLoading({ label, children }: { label: string; children: ReactNode }) {
	const shown = useSpinDelay(true, { delay: 1000, minDuration: 0, ssr: false });
	if (!shown) {
		return null;
	}
	return <LoadingRegion label={label}>{children}</LoadingRegion>;
}

/** GitHub setup instructions and the button that opens the installation page. */
export function InstallActionSkeleton() {
	return (
		<WhileLoading label="Loading the GitHub App link…">
			<div className="space-y-6">
				<div className="space-y-2">
					<Skeleton className="h-5 w-3/4" />
					<Skeleton className="h-5 w-1/2" />
					<Skeleton className="h-5 w-full" />
				</div>
				<Skeleton className="h-9 w-48 max-w-full" />
			</div>
		</WhileLoading>
	);
}

/** The fields depend on the linked account, so the first step stands in until the server answers. */
export function GitLabWizardSkeleton() {
	return (
		<WhileLoading label="Loading the GitLab setup…">
			<div className="space-y-6">
				<Skeleton className="h-5 w-full max-w-md" />
				<div className="flex items-center gap-2">
					{[0, 1, 2].map((index) => (
						<div key={index} className="flex items-center gap-2">
							<Skeleton className="size-6 rounded-full" />
							<Skeleton className="hidden h-5 w-16 sm:block" />
							{index < 2 && <Skeleton className="h-px w-6 sm:w-8" />}
						</div>
					))}
				</div>
				<div className="flex flex-col gap-4">
					<div className="flex flex-col gap-2">
						<Skeleton className="h-5 w-28" />
						<Skeleton className="h-9 w-full" />
						<Skeleton className="h-5 w-3/4" />
					</div>
					<div className="flex flex-col gap-2">
						<Skeleton className="h-5 w-24" />
						<Skeleton className="h-9 w-full" />
						<Skeleton className="h-10 w-full" />
					</div>
					<Skeleton className="h-9 w-full" />
				</div>
			</div>
		</WhileLoading>
	);
}
