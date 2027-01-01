import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";

/**
 * The shapes the practice surfaces resolve into, drawn before the data arrives.
 *
 * Every row count is a required prop: a default is a count that can silently disagree with the
 * caller's page size, which is the jump a skeleton exists to prevent.
 */
export interface PracticeListSkeletonProps {
	rows: number;
}

export function PracticeListSkeleton({ rows }: PracticeListSkeletonProps) {
	return (
		<div className="space-y-2" aria-hidden>
			{Array.from({ length: rows }, (_, index) => (
				<div key={index} className="flex items-center gap-3 rounded-lg border p-3">
					<Skeleton className="size-8 shrink-0 rounded-md" />
					<div className="min-w-0 flex-1 space-y-2">
						<Skeleton className="h-4 w-full max-w-64" />
						<Skeleton className="h-3 w-full max-w-40" />
					</div>
					<Skeleton className="h-5 w-16 shrink-0 rounded-md" />
				</div>
			))}
		</div>
	);
}

export interface PracticeTreeSkeletonProps {
	groups: number;
	practicesPerGroup: number;
}

export function PracticeTreeSkeleton({ groups, practicesPerGroup }: PracticeTreeSkeletonProps) {
	return (
		<div className="space-y-6" aria-hidden>
			{Array.from({ length: groups }, (_, index) => (
				<div key={index} className="space-y-3">
					<div className="flex items-center gap-2">
						<Skeleton className="size-6 rounded-md" />
						<Skeleton className="h-5 w-full max-w-56" />
					</div>
					<PracticeListSkeleton rows={practicesPerGroup} />
				</div>
			))}
		</div>
	);
}

export interface PracticeReleaseSkeletonProps {
	/** Changed fields to draw. The count is unknown until the update loads, so the caller guesses. */
	rows: number;
}

/** Mirrors {@link PracticeReleaseReview}: its heading, the field comparison, and the two actions. */
export function PracticeReleaseSkeleton({ rows }: PracticeReleaseSkeletonProps) {
	return (
		<LoadingRegion label="Loading the update…">
			<div className="space-y-5">
				<div className="space-y-2">
					<Skeleton className="h-6 w-full max-w-56" />
					<Skeleton className="h-4 w-full max-w-lg" />
				</div>
				<div className="space-y-5">
					{Array.from({ length: rows }, (_, index) => (
						<div key={index} className="space-y-2">
							<Skeleton className="h-5 w-32" />
							<Skeleton className="h-14 w-full" />
							<Skeleton className="h-6 w-48" />
						</div>
					))}
				</div>
				<div className="flex flex-wrap gap-2">
					<Skeleton className="h-9 w-44" />
					<Skeleton className="h-9 w-40" />
				</div>
			</div>
		</LoadingRegion>
	);
}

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

/** Mirrors the Feedback mode tab: the workspace default and sending cards over the practice list. */
export function FeedbackModeSkeleton() {
	return (
		<LoadingRegion label="Loading feedback settings…">
			<div className="space-y-6">
				<Skeleton className="h-64 w-full rounded-xl" />
				<Skeleton className="h-56 w-full rounded-xl" />
				<PracticeTreeSkeleton groups={3} practicesPerGroup={3} />
			</div>
		</LoadingRegion>
	);
}
