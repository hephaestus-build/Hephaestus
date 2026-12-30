import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableRow } from "@/components/ui/table";

const SKELETON_ROWS = 6;

/** The table of people before it can draw: its code or its people are still on their way. */
export function PeopleListLoading() {
	return (
		<Table bordered aria-label="Loading people" aria-busy="true">
			<TableBody>
				{Array.from({ length: SKELETON_ROWS }, (_, index) => (
					<TableRow key={index} variant="static" aria-hidden>
						<TableCell>
							<div className="flex items-center gap-3">
								<Skeleton className="size-8 rounded-full" />
								<div className="space-y-1.5">
									<Skeleton className="h-4 w-40" />
									<Skeleton className="h-3 w-16" />
								</div>
								<Skeleton className="ml-auto h-4 w-1/2" />
							</div>
						</TableCell>
					</TableRow>
				))}
			</TableBody>
		</Table>
	);
}
