import { Link } from "@tanstack/react-router";
import { type ReactNode, useEffect, useId, useRef } from "react";

import type { PublicUsageFigures } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { formatNumber } from "@/lib/numbers";

export type PublicUsagePageState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	/** The operator has not turned the page on, or turned it off. */
	| { status: "unavailable" }
	/** The totals, or no figures while fewer than 5 developers had their work reviewed. */
	| { status: "ready"; figures: PublicUsageFigures | undefined };

export interface PublicUsagePageProps {
	back?: ReactNode;
	state: PublicUsagePageState;
}

const FIGURES: { key: keyof PublicUsageFigures; label: string; definition: string }[] = [
	{
		key: "workspaces",
		label: "Workspaces",
		definition: "Workspaces with at least one observation from a practice review.",
	},
	{
		key: "reviewedPeople",
		label: "Developers whose work was reviewed",
		definition: "People with at least one observation on their work, each counted once.",
	},
	{
		key: "reviewedWork",
		label: "Reviewed work",
		definition: "Work with at least one observation, such as a pull request, each counted once.",
	},
];

/** Hephaestus in numbers: the current totals of this server. */
export function PublicUsagePage({ back, state }: PublicUsagePageProps) {
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
	return (
		<PageLayout>
			<PageHeader
				back={back}
				headingId={headingId}
				title="Hephaestus in numbers"
				description={
					state.status === "unavailable"
						? "This server does not publish its figures."
						: "Practice reviews on this server, as current totals."
				}
			/>
			{state.status === "loading" && <PublicUsageSkeleton />}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load the figures"
					pending={state.pending}
					onRetry={state.onRetry}
					retryRef={retryRef}
				/>
			)}
			{state.status === "ready" &&
				(state.figures === undefined ? (
					<p className="rounded-lg border p-4 text-muted-foreground">
						Not enough activity yet. The figures appear when at least 5 developers had their work
						reviewed.
					</p>
				) : (
					<UsageFigures figures={state.figures} />
				))}
			<footer className="border-t pt-4 text-sm text-muted-foreground">
				<Link
					to="/privacy"
					className="font-medium underline underline-offset-4 hover:text-foreground"
				>
					Read the privacy notice
				</Link>
			</footer>
		</PageLayout>
	);
}

function UsageFigures({ figures }: { figures: PublicUsageFigures }) {
	return (
		<dl className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
			{FIGURES.map(({ key, label, definition }) => (
				<div key={key} className="flex flex-col gap-2 rounded-xl border bg-card p-4">
					<dt className="text-sm font-medium">{label}</dt>
					<dd className="flex flex-col gap-2">
						<span className="text-3xl type-display tabular-nums">{formatNumber(figures[key])}</span>
						<span className="text-sm text-muted-foreground">{definition}</span>
					</dd>
				</div>
			))}
		</dl>
	);
}

function PublicUsageSkeleton() {
	const status = useRef<HTMLParagraphElement>(null);
	// Written one frame after the region mounts, as in PageSkeleton: text already inside a new live region is no
	// change, so it would not be announced.
	useEffect(() => {
		const frame = requestAnimationFrame(() => {
			if (status.current) {
				status.current.textContent = "Loading the figures…";
			}
		});
		return () => cancelAnimationFrame(frame);
	}, []);
	return (
		<>
			<p ref={status} role="status" className="sr-only" />
			<div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3" aria-hidden>
				{FIGURES.map((figure) => (
					<Skeleton key={figure.key} className="h-36 rounded-xl" />
				))}
			</div>
		</>
	);
}
