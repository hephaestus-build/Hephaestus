import type { ReactElement } from "react";

import type { AdmittedWorkItem, FigJamBoardRow, WorkCount } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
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
	files?: PanelState<{
		items: readonly AdmittedWorkItem[];
		incomplete: boolean;
		previous?: () => void;
		next?: () => void;
	}>;
	state: PanelState<{ boards: readonly FigJamBoardRow[]; total?: WorkCount } & MorePages>;
	itemLink: (id: string, type?: string) => ReactElement;
}

/** Connected designs and the reader’s own submissions stay separate even when their names match. */
export function BoardTable({ state, itemLink, files }: BoardTableProps) {
	let pending = null;
	if (state.status === "loading") {
		pending = (
			<LoadingRegion label="Loading boards…">
				<div className="space-y-2">
					<Skeleton className="h-12 w-full" />
					<Skeleton className="h-12 w-full" />
				</div>
			</LoadingRegion>
		);
	} else if (state.status === "error") {
		pending = <QueryErrorAlert title="We could not load the boards" {...state} />;
	}
	if (pending && !files) {
		return pending;
	}
	const { boards, total, refreshFailure, ...more } =
		state.status === "ready"
			? state
			: {
					boards: [],
					total: undefined,
					refreshFailure: undefined,
					hasMore: false,
					isLoadingMore: false,
					onLoadMore: () => undefined,
				};
	const designs = files?.status === "ready" ? files.items : [];
	const empty = boards.length === 0 && !more.hasMore && designs.length === 0;
	return (
		<div data-agent-hidden className="min-w-0 space-y-2">
			{pending}
			{refreshFailure && (
				<QueryErrorAlert title="We could not refresh the boards" {...refreshFailure} />
			)}
			{files?.status === "loading" && (
				<LoadingRegion label="Loading designs…">
					<Skeleton className="h-12 w-full" />
				</LoadingRegion>
			)}
			{files?.status === "error" && (
				<QueryErrorAlert title="Couldn’t load files from Figma" {...files} />
			)}
			{files?.status === "ready" && files.incomplete && (
				<p role="status">Some files are unavailable. Try again later.</p>
			)}
			{!pending &&
			empty &&
			(!files ||
				(files.status === "ready" && !files.incomplete && !files.previous && !files.next)) ? (
				<EmptyState
					variant="plain"
					title={files ? "No designs to show" : "No boards in this period"}
					description={
						files
							? "Include a file in the Figma connection or send a selection from FigJam."
							: "The boards that you submit from FigJam are here. Only you can see them."
					}
				/>
			) : (
				!empty && (
					<>
						<p role="status" className="text-sm text-muted-foreground">
							{total && `${formatNumber(total.count)} ${total.count === 1 ? "board" : "boards"}. `}
							Only you can see the boards that you submitted.
						</p>
						<ItemScope items={[...designs, ...boards].map(({ reference }) => reference)}>
							<Table aria-label="Designs" stacked>
								<TableHeader>
									<TableRow variant="static">
										<TableHead className="w-full">Design</TableHead>
										<TableHead>Source</TableHead>
										<TableHead>Submitted</TableHead>
										<TableHead>Part</TableHead>
										<TableHead numeric>Submissions</TableHead>
										<TableHead numeric>Sections</TableHead>
										<TableHead numeric>Sticky notes</TableHead>
										<TableHead>Kept until</TableHead>
									</TableRow>
								</TableHeader>
								<TableBody>
									{designs.map((file) => (
										<TableRow key={file.id}>
											<TableCell className="min-w-56 whitespace-normal">
												<WorkReference item={file.reference} itemId={file.id} itemLink={itemLink} />
											</TableCell>
											<TableCell label="Source">
												{file.reference.noun.one} · {file.reference.path ?? "Connected file"}
											</TableCell>
											<TableCell colSpan={6} label="Access">
												From {file.reference.origin.name}
											</TableCell>
										</TableRow>
									))}
									{boards.map((board) => (
										<TableRow key={board.id}>
											<TableCell className="min-w-56 whitespace-normal">
												<WorkReference
													item={board.reference}
													itemId={board.id}
													itemLink={itemLink}
												/>
											</TableCell>
											<TableCell label="Source">FigJam selection · Sent by you</TableCell>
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
				)
			)}
			{files?.status === "ready" && (files.previous ?? files.next) && (
				<div className="flex flex-wrap gap-2">
					<Button size="sm" variant="outline" disabled={!files.previous} onClick={files.previous}>
						Previous files
					</Button>
					<Button size="sm" variant="outline" disabled={!files.next} onClick={files.next}>
						Next files
					</Button>
				</div>
			)}
			<LoadMore {...more} items="more boards" loadOnPress />
		</div>
	);
}
