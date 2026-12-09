import { FolderXIcon } from "lucide-react";
import { useId } from "react";

import type { ReviewFileCoverage, ReviewPair } from "@tumaet/hephaestus-sdk/generated/types.gen";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { definitionFor, type StatusDef } from "@/components/common/status-def";
import { COVERAGE_MARK_DEFS } from "@/components/practice-vocabulary/coverage-mark-defs";
import { withheldContentWords } from "@/components/practice-vocabulary/review-content-state";
import { reviewReasonSentence } from "@/components/practice-vocabulary/review-status-defs";
import {
	SCAN_ENTRY_DEFS,
	SCAN_EXCLUSION_SENTENCES,
} from "@/components/practice-vocabulary/scan-entry-defs";
import {
	Empty,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";
import { Tree, TreeSkeleton } from "@/components/ui/tree";
import { formatNumber } from "@/lib/numbers";

import { type CoverageTree, coverageTree, type NodeCoverage } from "./coverage-tree";

export type FileCoverageState = PanelState<{ coverage: ReviewFileCoverage }>;

export interface FileCoverageTreeProps {
	state: FileCoverageState;
	/** Heading for practices that cover the whole item. */
	itemHeading?: string;
	/** Where one observation of this review opens. */
	observationHref: (resultId: string) => string;
}

/** Above this many files, the tree renders only the rows near the scroll position. */
const WINDOWED_FROM = 200;

/**
 * Which files a review covered, practice by practice: each folder and file shows what became of the
 * practices under it, and each practice row opens its observation when the reader may open it. A
 * row that is not reviewed or withheld says so, and never what the work is like.
 */
export function FileCoverageTree({
	state,
	itemHeading = "Whole repository",
	observationHref,
}: FileCoverageTreeProps) {
	const id = useId();
	if (state.status === "loading") {
		return <TreeSkeleton />;
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the files this review covered"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { coverage } = state;
	const withheld = withheldContentWords(coverage.contentState);
	if (withheld !== undefined) {
		return <p className="text-sm text-muted-foreground">{withheld}</p>;
	}
	const names = new Map(coverage.practices.map((p) => [p.practiceSlug, p.practiceName]));
	const tree = coverageTree(coverage.files, (slug) => names.get(slug) ?? slug, observationHref);
	const wholeRepository = coverage.practices.flatMap((practice) =>
		practice.level === "ITEM" && practice.item !== null
			? [{ name: practice.practiceName, pair: practice.item }]
			: [],
	);
	if (tree.items.length === 0 && wholeRepository.length === 0) {
		return (
			<Empty>
				<EmptyHeader>
					<EmptyMedia variant="icon">
						<FolderXIcon aria-hidden />
					</EmptyMedia>
					<EmptyTitle>No files in this review</EmptyTitle>
					<EmptyDescription>The review planned no practice for any file.</EmptyDescription>
				</EmptyHeader>
			</Empty>
		);
	}
	return (
		<div className="flex flex-col gap-6">
			{wholeRepository.length > 0 && (
				<section aria-labelledby={`${id}-repository`} className="flex flex-col gap-2">
					<h4 id={`${id}-repository`} className="text-sm font-medium">
						{itemHeading}
					</h4>
					<ul className="flex flex-col gap-1">
						{wholeRepository.map(({ name, pair }) => (
							<li
								key={pair.practiceSlug}
								className="flex items-center justify-between gap-2 text-sm"
							>
								{pair.resultId === null ? (
									<span className="min-w-0 truncate">{name}</span>
								) : (
									<a
										href={observationHref(pair.resultId)}
										className="min-w-0 truncate underline-offset-4 hover:underline"
									>
										{name}
									</a>
								)}
								<span className="flex items-center gap-1 text-xs text-muted-foreground">
									<PairStatus pair={pair} />
								</span>
							</li>
						))}
					</ul>
				</section>
			)}
			{tree.items.length > 0 && (
				<section aria-labelledby={`${id}-files`} className="flex flex-col gap-2">
					<h4 id={`${id}-files`} className="text-sm font-medium">
						Per file
					</h4>
					<Tree
						aria-labelledby={`${id}-files`}
						items={tree.items}
						windowed={
							coverage.files.length > WINDOWED_FROM ? { rowHeight: 32, height: 480 } : undefined
						}
						renderEnd={(item) => <RowEnd tree={tree} value={item.value} />}
					/>
					{coverage.truncated && coverage.fileCount !== null && (
						<p className="text-sm text-muted-foreground">
							Shows the first {formatNumber(coverage.files.length)} of{" "}
							{formatNumber(coverage.fileCount)} files.
						</p>
					)}
				</section>
			)}
			<ExcludedFiles coverage={coverage} />
		</div>
	);
}

function RowEnd({ tree, value }: { tree: CoverageTree; value: string }) {
	const row = tree.pairs.get(value);
	if (row !== undefined) {
		return <PairStatus pair={row.pair} />;
	}
	const node = tree.coverage.get(value);
	return node === undefined ? null : <NodeStatus node={node} />;
}

function NodeStatus({ node }: { node: NodeCoverage }) {
	return (
		<>
			<Mark def={definitionFor(COVERAGE_MARK_DEFS, node.mark)} />
			{node.mark !== "WITHHELD" && node.withheld > 0 && (
				<span>· {formatNumber(node.withheld)} withheld</span>
			)}
		</>
	);
}

/** A practice's pair: its status, and the recorded reason when this build knows the code. */
function PairStatus({ pair }: { pair: ReviewPair }) {
	const reason =
		pair.status === "WITHHELD" || pair.status === "NOT_REVIEWED"
			? reviewReasonSentence(pair.reason)
			: undefined;
	return (
		<>
			<Mark def={definitionFor(SCAN_ENTRY_DEFS, pair.status)} />
			{reason !== undefined && <span className="hidden sm:inline">· {reason}</span>}
		</>
	);
}

function Mark({ def }: { def: StatusDef }) {
	const Icon = def.icon;
	return (
		<span className="inline-flex items-center gap-1">
			<Icon aria-hidden className="size-3.5" />
			{def.label}
		</span>
	);
}

/**
 * Files the inventory left out before planning. Without that list (a review with no inventory, or one
 * whose record expired) the page says it does not list them, never a count.
 */
function ExcludedFiles({ coverage }: { coverage: ReviewFileCoverage }) {
	const id = useId();
	if (coverage.excluded === null) {
		return (
			<p className="text-sm text-muted-foreground">
				This review does not list the files it left out.
			</p>
		);
	}
	const total = coverage.excludedCount ?? coverage.excluded.length;
	if (total === 0) {
		return null;
	}
	// A capped list would undercount each reason, so only a complete list is split by reason.
	const reasons =
		coverage.excludedTruncated === true
			? []
			: Object.entries(SCAN_EXCLUSION_SENTENCES).flatMap(([reason, sentence]) => {
					const count = coverage.excluded?.filter((file) => file.reason === reason).length ?? 0;
					return count > 0 ? [{ reason, sentence, count }] : [];
				});
	return (
		<section aria-labelledby={`${id}-excluded`} className="flex flex-col gap-1 text-sm">
			<h4 id={`${id}-excluded`} className="font-medium">
				Left out before the review
			</h4>
			{reasons.length === 0 && (
				<p className="text-muted-foreground">
					{formatNumber(total)} {total === 1 ? "file was" : "files were"} too large or binary.
				</p>
			)}
			<ul className="flex flex-col gap-1 text-muted-foreground">
				{reasons.map(({ reason, sentence, count }) => (
					<li key={reason}>
						{formatNumber(count)} {count === 1 ? "file" : "files"}. {sentence}
					</li>
				))}
			</ul>
		</section>
	);
}
