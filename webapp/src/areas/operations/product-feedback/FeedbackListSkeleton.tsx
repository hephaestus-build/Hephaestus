import { Card, CardContent, CardHeader } from "@/components/ui/card";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";

export function FeedbackListSkeleton() {
	return (
		<LoadingRegion label="Loading reports">
			<ul className="flex flex-col gap-3">
				{Array.from({ length: 3 }, (_, index) => (
					<li key={index} aria-hidden>
						<Card>
							<CardHeader>
								<Skeleton className="h-5 w-40" />
							</CardHeader>
							<CardContent className="flex flex-col gap-2">
								<Skeleton className="h-4 w-full" />
								<Skeleton className="h-4 w-2/3" />
							</CardContent>
						</Card>
					</li>
				))}
			</ul>
		</LoadingRegion>
	);
}
