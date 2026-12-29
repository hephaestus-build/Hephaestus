import { Link } from "@tanstack/react-router";
import { RouteIcon, XIcon } from "lucide-react";
import type { ComponentProps } from "react";

import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Button, buttonVariants } from "@/components/ui/button";
import { ButtonGroup, ButtonGroupText } from "@/components/ui/button-group";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

import { type RecordRef, traceLevel } from "./review-layers";
import type { ReviewSelectionKind } from "./review-selection";

/** The selection's name, read from its record: never its id, which no reader knows it by. */
export type ReviewSelectionName = PanelState<{ name: string; traceInDrawer?: boolean }>;

interface RecordTraceLinkProps extends Pick<
	ComponentProps<"a">,
	"className" | "children" | "aria-label" | "title"
> {
	record: RecordRef;
	workspaceSlug?: string;
	levelSearch: Record<string, unknown>;
}

export function RecordTraceLink({
	record,
	workspaceSlug,
	levelSearch,
	...props
}: RecordTraceLinkProps) {
	if (record.kind === "review" && workspaceSlug !== undefined) {
		return (
			<Link
				to="/w/$workspaceSlug/reviews/$reviewId"
				params={{ workspaceSlug, reviewId: record.id }}
				search={{ view: "trace" }}
				{...props}
			/>
		);
	}
	return <DetailStackLink entry={traceLevel(record)} single levelSearch={levelSearch} {...props} />;
}

export interface ReviewSelectionBarProps {
	workspaceSlug?: string;
	kind: ReviewSelectionKind;
	name: ReviewSelectionName;
	/** The tracked record, whose trace "Show trace" opens. */
	trace?: RecordRef;
	onClear: () => void;
	/** Said beside the selection on a tab that does not narrow by it. */
	note?: string;
}

const TRACE_BUTTON = buttonVariants({ variant: "outline", size: "sm" });

const UNNAMED: Record<ReviewSelectionKind, string> = {
	item: "a piece of work",
	review: "a review",
	result: "a result",
	feedback: "a piece of feedback",
	practice: "a practice",
};

/**
 * The one record tracked from a row, above every tab, so the reader always sees what the tables are
 * narrowed to and can stop tracking it in one step.
 */
export function ReviewSelectionBar({
	workspaceSlug,
	kind,
	name,
	trace,
	onClear,
	note,
}: ReviewSelectionBarProps) {
	const shown = name.status === "ready" ? name.name : UNNAMED[kind];
	return (
		<div
			role="group"
			aria-label="Selection"
			className="flex min-w-0 flex-wrap items-center gap-2 text-sm"
		>
			<ButtonGroup aria-label="Tracked record" className="min-w-0">
				<ButtonGroupText className="min-w-0 sm:max-w-md">
					<span className="shrink-0 text-muted-foreground">Tracking:</span>
					{name.status === "loading" ? (
						<>
							<Skeleton aria-hidden className="h-4 w-40 max-w-full" />
							<span className="sr-only">{UNNAMED[kind]}</span>
						</>
					) : (
						<span className="truncate font-medium" title={shown}>
							{shown}
						</span>
					)}
				</ButtonGroupText>
				<Button
					variant="outline"
					size="icon-sm"
					className="shrink-0!"
					aria-label={`Stop tracking (${shown})`}
					onClick={onClear}
				>
					<XIcon aria-hidden />
				</Button>
			</ButtonGroup>
			{trace !== undefined && (
				<RecordTraceLink
					record={trace}
					workspaceSlug={
						name.status === "ready" && name.traceInDrawer === true ? undefined : workspaceSlug
					}
					levelSearch={{ focus: undefined, queue: undefined }}
					className={TRACE_BUTTON}
				>
					<RouteIcon aria-hidden data-icon="inline-start" />
					Show trace
				</RecordTraceLink>
			)}
			{note !== undefined && <span className="text-xs text-muted-foreground">{note}</span>}
		</div>
	);
}
