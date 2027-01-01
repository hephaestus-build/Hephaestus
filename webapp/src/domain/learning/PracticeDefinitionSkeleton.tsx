import { Skeleton } from "@/components/ui/skeleton";

/**
 * Mirrors {@link WorkspacePracticeDefinitionPreview}, so the panel does not reflow when the definition lands.
 */
export function PracticeDefinitionSkeleton() {
	return (
		<div className="space-y-6" aria-hidden>
			<div className="space-y-2">
				<Skeleton className="h-5 w-full max-w-2xl" />
				<Skeleton className="h-5 w-full max-w-xl" />
			</div>
			<div className="space-y-2">
				<Skeleton className="h-4 w-32" />
				<Skeleton className="h-4 w-full max-w-lg" />
			</div>
			<div className="space-y-px pt-2">
				{Array.from({ length: 3 }, (_, index) => (
					<Skeleton key={index} className="h-12 w-full" />
				))}
			</div>
		</div>
	);
}
