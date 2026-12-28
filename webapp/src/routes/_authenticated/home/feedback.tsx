import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { z } from "zod";

import { listMyHomeFeedbackOptions } from "@/api/@tanstack/react-query.gen";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import { HomeFeedbackList } from "@/routes/-HomeFeedbackList";

export const Route = createFileRoute("/_authenticated/home/feedback")({
	validateSearch: z.object({
		view: z.enum(["open", "closed", "all"]).optional().catch(undefined),
		feedback: z.uuid().optional().catch(undefined),
		workspace: z.string().optional().catch(undefined),
		practice: z.string().optional().catch(undefined),
		period: z.enum(["30", "90", "365"]).optional().catch(undefined),
	}),
	head: () => ({ meta: [{ title: "All feedback · Hephaestus" }] }),
	component: AllFeedback,
});

function AllFeedback() {
	const search = Route.useSearch();
	const {
		view = "open",
		feedback: selected,
		workspace: workspaceFilter,
		practice,
		period,
	} = search;
	const navigate = useNavigate({ from: Route.fullPath });
	const result = useQuery(listMyHomeFeedbackOptions());
	const [limit, setLimit] = useState(25);
	const rows = result.isError ? [] : (result.data?.feedback ?? []);
	const available = new Map(rows.map(({ workspace }) => [workspace.slug, workspace.name]));
	const practices = new Map(
		rows
			.filter(
				(row) =>
					row.feedback.practiceSlug !== "" &&
					(workspaceFilter === undefined || row.workspace.slug === workspaceFilter),
			)
			.map(({ feedback }) => [feedback.practiceSlug, feedback.practice]),
	);
	const now = useNow();
	const after = period === undefined ? 0 : now - Number(period) * 86_400_000;
	const filtered = rows.filter(
		(row) =>
			(workspaceFilter === undefined || row.workspace.slug === workspaceFilter) &&
			(practice === undefined || row.feedback.practiceSlug === practice) &&
			row.feedback.preparedAt.getTime() >= after,
	);
	const open = filtered.filter(({ feedback }) => feedback.open).length;
	const visible = filtered.filter(
		({ feedback: card }) =>
			view === "all" || card.open === (view === "open") || card.id === selected,
	);
	const update = (next: Partial<typeof search>) => {
		setLimit(25);
		void navigate({
			search: (previous) => ({ ...previous, feedback: undefined, ...next }),
			resetScroll: false,
		});
	};
	return (
		<PageLayout width="focused">
			<PageHeader
				title="All feedback"
				back={<PageBackLink render={<Link to="/home" />}>Home</PageBackLink>}
			/>
			<div className="flex flex-wrap items-center gap-2">
				<SegmentedControl
					aria-label="Feedback state"
					value={view}
					onValueChange={(value) => update({ view: value ?? undefined })}
				>
					<SegmentedControlItem value="open">Open {result.isSuccess && open}</SegmentedControlItem>
					<SegmentedControlItem value="closed">Closed</SegmentedControlItem>
					<SegmentedControlItem value="all">All</SegmentedControlItem>
				</SegmentedControl>
				{available.size > 1 && (
					<Filter
						label="Workspace"
						value={workspaceFilter}
						choices={available}
						onChange={(value) => update({ workspace: value, practice: undefined })}
					/>
				)}
				<Filter
					label="Practice"
					value={practice}
					choices={practices}
					onChange={(value) => update({ practice: value })}
				/>
				<Filter
					label="All time"
					name="Period"
					value={period}
					choices={
						new Map([
							["30", "Last 30 days"],
							["90", "Last 90 days"],
							["365", "Last year"],
						])
					}
					onChange={(value) =>
						update({
							period: value === "30" || value === "90" || value === "365" ? value : undefined,
						})
					}
				/>
			</div>
			{result.isPending && <Skeleton className="h-28 w-full" />}
			{result.isError && (
				<QueryErrorAlert
					title="We could not load your feedback"
					error={result.error}
					pending={result.isFetching}
					onRetry={() => {
						void result.refetch();
					}}
				/>
			)}
			{result.isSuccess &&
				result.data.unavailable.map(({ slug, name }) => (
					<p key={slug} className="text-sm">
						We could not read {name}.{" "}
						<Button
							variant="link"
							onClick={() => {
								setLimit(25);
								void result.refetch();
							}}
						>
							Try again
						</Button>
					</p>
				))}
			{result.isSuccess &&
				(visible.length > 0 ? (
					<HomeFeedbackList
						rows={visible.slice(0, limit)}
						showWorkspace={available.size > 1}
						selected={selected}
						onSelect={(id) => {
							void navigate({
								search: (previous) => ({ ...previous, feedback: id }),
								resetScroll: false,
							});
						}}
					/>
				) : (
					<p className="text-sm text-muted-foreground">No feedback matches this view.</p>
				))}
			{limit < visible.length && (
				<Button variant="outline" onClick={() => setLimit((size) => size + 25)}>
					Show more
				</Button>
			)}
		</PageLayout>
	);
}

function Filter({
	label,
	name,
	value,
	choices,
	onChange,
}: {
	label: string;
	name?: string;
	value?: string;
	choices: Map<string, string>;
	onChange: (value: string | undefined) => void;
}) {
	return (
		<select
			aria-label={name ?? label}
			value={value ?? ""}
			onChange={(event) => onChange(event.target.value || undefined)}
			className="h-8 max-w-full rounded-md border bg-background px-2 text-sm text-foreground"
		>
			<option value="">{label}</option>
			{[...choices].map(([id, title]) => (
				<option key={id} value={id}>
					{title}
				</option>
			))}
		</select>
	);
}
