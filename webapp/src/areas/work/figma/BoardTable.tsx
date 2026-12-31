import type { ReactElement } from "react";

import type { FigJamBoardRow, WorkCount } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { ItemScope } from "@/integrations/items/ItemReference";
import { WorkReference } from "@/integrations/items/WorkRow";
import { formatDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

export interface BoardTableProps {
	state: PanelState<{ boards: readonly FigJamBoardRow[]; total?: WorkCount } & MorePages>;
	itemLink: (id: string, type?: string) => ReactElement;
}

/** The FigJam boards that the reader submitted, the last submission first. */
export function BoardTable({ state, itemLink }: BoardTableProps) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading boards…">
				<div className="space-y-2">
					<Skeleton className="h-12 w-full" />
					<Skeleton className="h-12 w-full" />
				</div>
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load the boards" {...state} />;
	}
	const { boards, total, refreshFailure, ...more } = state;
	return (
		<div data-agent-hidden className="min-w-0 space-y-2">
			{refreshFailure && (
				<QueryErrorAlert title="We could not refresh the boards" {...refreshFailure} />
			)}
			{boards.length === 0 && !more.hasMore ? (
				<EmptyState
					variant="plain"
					title="No boards in this period"
					description="The boards that you submit from FigJam are here. Only you can see them."
				/>
			) : (
				<>
					<p role="status" className="text-sm text-muted-foreground">
						{total && `${formatNumber(total.count)} ${total.count === 1 ? "board" : "boards"}. `}
						Only you can see the boards that you submitted.
					</p>
					<ItemScope items={boards.map(({ reference }) => reference)}>
						<Table aria-label="Boards" stacked>
							<TableHeader>
								<TableRow variant="static">
									<TableHead className="w-full">Board</TableHead>
									<TableHead>Submitted</TableHead>
									<TableHead>Part</TableHead>
									<TableHead numeric>Submissions</TableHead>
									<TableHead numeric>Sections</TableHead>
									<TableHead numeric>Sticky notes</TableHead>
									<TableHead>Kept until</TableHead>
								</TableRow>
							</TableHeader>
							<TableBody>
								{boards.map((board) => (
									<TableRow key={board.id}>
										<TableCell className="min-w-56 whitespace-normal">
											<WorkReference item={board.reference} itemId={board.id} itemLink={itemLink} />
										</TableCell>
										<TableCell label="Submitted">
											<RelativeTime value={board.submittedAt} />
										</TableCell>
										<TableCell label="Part">
											{board.extent === "WHOLE_PAGE" ? "Whole page" : "Part of a page"}
										</TableCell>
										<TableCell numeric label="Submissions">
											{formatNumber(board.submissions)}
										</TableCell>
										<TableCell numeric label="Sections">
											{board.sections !== undefined && formatNumber(board.sections)}
										</TableCell>
										<TableCell numeric label="Sticky notes">
											{board.stickies !== undefined && formatNumber(board.stickies)}
										</TableCell>
										<TableCell label="Kept until">{formatDate(board.expiresAt)}</TableCell>
									</TableRow>
								))}
							</TableBody>
						</Table>
					</ItemScope>
				</>
			)}
			<LoadMore {...more} items="more boards" loadOnPress />
		</div>
	);
}
