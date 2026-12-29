import { cn } from "cn";
import type { ReactNode } from "react";

import { Card, CardHeader } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { useSpinDelay } from "@/lib/use-spin-delay";

/**
 * The stand-ins show only after a second. The provider options usually arrive sooner, and a
 * stand-in that shows and goes at once reads as a fault. A caller mounts one only while the read is
 * on its way, so it has no minimum time to hold. `ssr: false`, or a stand-in that mounts with the
 * read in flight shows at once.
 *
 * The shapes are aria-hidden, and a screen reader hears what loads instead. No `aria-busy`: the
 * stand-in leaves when the content arrives, and a busy ancestor can hold back the label.
 */
function WhileLoading({ label, children }: { label: string; children: ReactNode }) {
	const shown = useSpinDelay(true, { delay: 1000, minDuration: 0, ssr: false });
	if (!shown) {
		return null;
	}
	return (
		<div>
			<span className="sr-only">{label}</span>
			<div aria-hidden>{children}</div>
		</div>
	);
}

/**
 * The provider choice while it loads: the two cards of the provider selection page, in the same
 * grid and the same card.
 */
export function ProviderChoiceSkeleton() {
	return (
		<WhileLoading label="Loading the providers…">
			<div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
				{[0, 1].map((index) => (
					<Card key={index} className="h-full">
						<CardHeader>
							<div className="flex h-6 items-center gap-2">
								<Skeleton className="size-6" />
								<Skeleton className="h-5 w-20" />
							</div>
							<div>
								{["w-full", "w-3/4"].map((width, line) => (
									<div key={line} className="flex h-5 items-center">
										<Skeleton className={cn("h-4", width)} />
									</div>
								))}
							</div>
						</CardHeader>
					</Card>
				))}
			</div>
		</WhileLoading>
	);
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
