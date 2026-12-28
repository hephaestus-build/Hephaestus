import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useLocation, useNavigate } from "@tanstack/react-router";
import { LockKeyhole } from "lucide-react";
import { useState } from "react";
import { z } from "zod";

import { listMyHomeFeedbackOptions } from "@/api/@tanstack/react-query.gen";
import type { HomeFeedback } from "@/api/types.gen";
import { FeedbackCardsInfo } from "@/areas/mentor/feedback/FeedbackCardsInfo";
import { isResolvedOrClosedPreview } from "@/areas/mentor/feedback/practice-feedback-cards";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import { formatDate } from "@/lib/dates";
import { HomeFeedbackList } from "@/routes/-HomeFeedbackList";

export const Route = createFileRoute("/_authenticated/home/feedback")({
	validateSearch: z.object({
		view: z.enum(["open", "closed", "all"]).optional().catch(undefined),
		feedback: z.uuid().optional().catch(undefined),
		workspace: z.string().optional().catch(undefined),
		practice: z.string().optional().catch(undefined),
		period: z.enum(["30", "90", "365"]).optional().catch(undefined),
		groupBy: z.enum(["practice"]).optional().catch(undefined),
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
		groupBy,
	} = search;
	const navigate = useNavigate({ from: Route.fullPath });
	const href = useLocation({ select: (location) => location.href });
	const result = useQuery(listMyHomeFeedbackOptions());
	const [limit, setLimit] = useState(25);
	const rows = result.isError ? [] : (result.data?.feedback ?? []);
	const available = new Map(rows.map(({ workspace }) => [workspace.slug, workspace.name]));
	const choices = new Map(
		rows
			.filter(
				(row) =>
					row.feedback.practiceSlug !== "" &&
					(workspaceFilter === undefined || row.workspace.slug === workspaceFilter),
			)
			.map(({ feedback, workspace }) => [
				practiceKey(workspace.slug, feedback.practiceSlug),
				{
					label:
						workspaceFilter === undefined && available.size > 1
							? `${feedback.practice} · ${workspace.name}`
							: feedback.practice,
					workspace: workspace.slug,
					practice: feedback.practiceSlug,
				},
			]),
	);
	const now = useNow();
	const after = period === undefined ? 0 : now - Number(period) * 86_400_000;
	const scoped = rows.filter(
		(row) =>
			(workspaceFilter === undefined || row.workspace.slug === workspaceFilter) &&
			(practice === undefined || row.feedback.practiceSlug === practice),
	);
	const filtered = scoped.filter(({ feedback }) => feedback.preparedAt.getTime() >= after);
	const open = filtered.filter(({ feedback }) => feedback.open);
	const closed = filtered.filter(({ feedback }) => isResolvedOrClosedPreview(feedback));
	const visible = { all: filtered, closed, open }[view];
	const shown = visible.slice(0, limit);
	const direct = scoped.find(({ feedback }) => feedback.id === selected);
	const selectedOutsideView =
		direct !== undefined && !visible.includes(direct) ? direct : undefined;
	if (direct !== undefined && selectedOutsideView === undefined && !shown.includes(direct)) {
		shown.push(direct);
	}
	const groups = new Map<string, { heading: string; cards: HomeFeedback[] }>();
	for (const row of shown) {
		const { workspace, feedback } = row;
		const day = formatDate(feedback.preparedAt);
		const byPractice = groupBy === "practice";
		const key = byPractice ? practiceKey(workspace.slug, feedback.practiceSlug) : day;
		const topic = feedback.practiceSlug === "" ? "Copies on the work" : feedback.practice;
		const group = groups.get(key) ?? {
			heading: byPractice ? `${workspace.name} · ${topic}` : day,
			cards: [],
		};
		group.cards.push(row);
		groups.set(key, group);
	}
	const update = (next: Partial<typeof search>) => {
		setLimit(25);
		const changesScope = "workspace" in next || "practice" in next;
		void navigate({
			search: (previous) => ({
				...previous,
				feedback: changesScope ? undefined : previous.feedback,
				...next,
			}),
			resetScroll: false,
		});
	};
	const renderCards = (cards: HomeFeedback[]) => (
		<HomeFeedbackList
			rows={cards}
			showWorkspace={available.size > 1}
			selected={selected}
			onDiscuss={(row, label) => {
				void navigate({
					to: "/w/$workspaceSlug/conversation",
					params: { workspaceSlug: row.workspace.slug },
					state: { feedbackDiscussion: { id: row.feedback.id, label, returnTo: href } },
				});
			}}
			onSelect={(id) => {
				void navigate({
					search: (previous) => ({ ...previous, feedback: id }),
					resetScroll: false,
				});
			}}
		/>
	);
	return (
		<PageLayout width="focused">
			<PageHeader
				title="All feedback"
				back={<PageBackLink render={<Link to="/home" />}>Home</PageBackLink>}
				status={
					<span className="inline-flex items-center gap-1.5 text-sm text-muted-foreground">
						<LockKeyhole className="size-3.5" aria-hidden /> Only you
						<FeedbackCardsInfo />
					</span>
				}
			/>
			<div className="flex flex-wrap items-center gap-2">
				<SegmentedControl
					aria-label="Feedback state"
					value={view}
					onValueChange={(value) => update({ view: value ?? undefined })}
				>
					<SegmentedControlItem value="open">
						Open {result.isSuccess ? open.length : undefined}
					</SegmentedControlItem>
					<SegmentedControlItem value="closed">
						Resolved and closed {result.isSuccess ? closed.length : undefined}
					</SegmentedControlItem>
					<SegmentedControlItem value="all">
						All {result.isSuccess ? filtered.length : undefined}
					</SegmentedControlItem>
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
					value={
						practice !== undefined && workspaceFilter !== undefined
							? practiceKey(workspaceFilter, practice)
							: undefined
					}
					choices={new Map([...choices].map(([key, { label }]) => [key, label]))}
					onChange={(value) => {
						const choice = value === undefined ? undefined : choices.get(value);
						update({ practice: choice?.practice, workspace: choice?.workspace ?? workspaceFilter });
					}}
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
			<div className="flex flex-wrap items-center justify-between gap-2">
				<p className="text-sm text-muted-foreground">Newest feedback first by date prepared</p>
				<SegmentedControl
					aria-label="Group feedback"
					value={groupBy ?? "date"}
					onValueChange={(value) =>
						update({ groupBy: value === "practice" ? "practice" : undefined })
					}
				>
					<SegmentedControlItem value="date">By date</SegmentedControlItem>
					<SegmentedControlItem value="practice">By practice</SegmentedControlItem>
				</SegmentedControl>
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
			{result.isSuccess && selected !== undefined && direct === undefined && (
				<p className="text-sm text-muted-foreground">This feedback is no longer listed here.</p>
			)}
			{selectedOutsideView && (
				<Section
					size="label"
					title="Selected feedback"
					description="This card is outside the current view."
				>
					{renderCards([selectedOutsideView])}
				</Section>
			)}
			{result.isSuccess && shown.length === 0 && (
				<p className="text-sm text-muted-foreground">No feedback matches this view.</p>
			)}
			{result.isSuccess &&
				[...groups].map(([key, { heading, cards }]) => (
					<section key={key} className="space-y-2">
						<h2 className="text-sm font-semibold">{heading}</h2>
						{renderCards(cards)}
					</section>
				))}
			{limit < visible.length && (
				<Button variant="outline" onClick={() => setLimit((size) => size + 25)}>
					Show more
				</Button>
			)}
		</PageLayout>
	);
}

function practiceKey(workspace: string, practice: string): string {
	return JSON.stringify([workspace, practice]);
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
