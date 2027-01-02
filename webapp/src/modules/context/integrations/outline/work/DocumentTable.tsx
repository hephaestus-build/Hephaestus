import type { ReactElement } from "react";

import type { OutlineDocumentRow, WorkCount } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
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
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { firstNonBlank } from "@/lib/text";
import { NoWork, StillImporting } from "@/modules/context/queries/work/NoWork";
import { WorkReference } from "@/modules/context/queries/work/WorkRow";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

export interface DocumentTableProps {
	state: PanelState<{ documents: readonly OutlineDocumentRow[]; total?: WorkCount } & MorePages>;
	/** The list is of documents as they are now, not of those that a period names. */
	current?: boolean;
	/** The names of the tools of the list whose first import still runs. The table says so, also when it is empty. */
	importing?: readonly string[];
	firstImport?: "failed" | "unfinished";
	integrationLink?: ReactElement;
	itemLink: (id: string, type?: string) => ReactElement;
	/** The documents of one collection. */
	collectionLink: (collectionId: string) => ReactElement;
}

function EmptyDocuments({
	firstImport,
	integrationLink,
	current,
	importing,
}: Pick<DocumentTableProps, "firstImport" | "integrationLink" | "current" | "importing">) {
	if (firstImport === "failed") {
		return (
			<EmptyState
				variant="plain"
				title="The first document sync failed"
				description="Check the connection and the selected collections, then try the sync again."
				action={
					integrationLink && <InlineLink render={integrationLink}>Open integrations</InlineLink>
				}
			/>
		);
	}
	if (firstImport === "unfinished") {
		return (
			<EmptyState
				variant="plain"
				title="No documents yet"
				description="The first document sync hasn’t finished. A workspace admin can check its status."
			/>
		);
	}
	return (
		<NoWork
			title={current === true ? "No documents here" : "No documents in this period"}
			importing={importing}
		/>
	);
}

/** Outline documents, the last edited first, with what Outline knows of each. */
export function DocumentTable({
	state,
	current = false,
	importing,
	firstImport,
	integrationLink,
	itemLink,
	collectionLink,
}: DocumentTableProps) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading documents…">
				<div className="space-y-2">
					<Skeleton className="h-12 w-full" />
					<Skeleton className="h-12 w-full" />
				</div>
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load the documents" {...state} />;
	}
	const { documents, total, refreshFailure, ...more } = state;
	return (
		<div data-agent-hidden className="min-w-0 space-y-2">
			{refreshFailure && (
				<QueryErrorAlert title="We could not refresh the documents" {...refreshFailure} />
			)}
			{documents.length === 0 && !more.hasMore ? (
				<EmptyDocuments {...{ firstImport, integrationLink, current, importing }} />
			) : (
				<>
					<StillImporting importing={importing} />
					{total && (
						<p role="status" className="text-sm text-muted-foreground">
							{formatNumber(total.count)} {total.count === 1 ? "document" : "documents"}
						</p>
					)}
					<ItemScope items={documents.map(({ reference }) => reference)}>
						<Table aria-label="Documents" stacked>
							<TableHeader>
								<TableRow variant="static">
									<TableHead className="w-full">Document</TableHead>
									<TableHead>Collection</TableHead>
									<TableHead>Last edited</TableHead>
									<TableHead numeric>Revisions</TableHead>
									<TableHead numeric>Unresolved comments</TableHead>
								</TableRow>
							</TableHeader>
							<TableBody>
								{documents.map((document) => (
									<DocumentLine
										key={document.id}
										document={document}
										itemLink={itemLink}
										collectionLink={collectionLink}
									/>
								))}
							</TableBody>
						</Table>
					</ItemScope>
				</>
			)}
			<LoadMore {...more} items="more documents" loadOnPress />
		</div>
	);
}

function DocumentLine({
	document,
	itemLink,
	collectionLink,
}: { document: OutlineDocumentRow } & Pick<DocumentTableProps, "itemLink" | "collectionLink">) {
	const { id, reference, collectionId, lastEditedAt, lastEditedBy } = document;
	const { place } = reference;
	const collection = isAvailableReference(place)
		? firstNonBlank(place.title, place.nativeLabel, place.path)
		: undefined;
	return (
		<TableRow>
			<TableCell className="min-w-56 whitespace-normal">
				<WorkReference item={reference} itemId={id} itemLink={itemLink} />
			</TableCell>
			<TableCell label="Collection" className="max-w-48 whitespace-normal">
				{collectionId !== undefined && collection !== undefined && (
					<InlineLink tone="inherit" render={collectionLink(collectionId)}>
						<bdi className="wrap-anywhere">{collection}</bdi>
					</InlineLink>
				)}
			</TableCell>
			<TableCell label="Last edited">
				<span className="flex flex-wrap items-center gap-x-2">
					<RelativeTime value={lastEditedAt} />
					{lastEditedBy && (
						<span className="inline-flex items-center gap-1 text-muted-foreground">
							by <ItemReference to={lastEditedBy} level="named" quiet />
						</span>
					)}
				</span>
			</TableCell>
			<TableCell numeric label="Revisions">
				{formatNumber(document.revisions)}
			</TableCell>
			<TableCell numeric label="Unresolved comments">
				{/* The label takes two lines in a stacked row, and the row does not grow with a label. */}
				<span className="block @max-2xl/table:min-h-10">
					{formatNumber(document.unresolvedComments)}
				</span>
			</TableCell>
		</TableRow>
	);
}
