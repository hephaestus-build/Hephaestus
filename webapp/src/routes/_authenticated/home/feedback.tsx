import { useInfiniteQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useLocation, useNavigate } from "@tanstack/react-router";
import { listMyHomeFeedbackInfiniteOptions } from "@/api/@tanstack/react-query.gen";

import { useState } from "react";
import { z } from "zod";

import type { HomeFeedback } from "@/api/types.gen";
import { FeedbackCardsInfo } from "@/areas/mentor/feedback/FeedbackCardsInfo";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import {
	Select,
	SelectTrigger,
	SelectValue,
	SelectContent,
	requireSelection,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import { formatDate } from "@/lib/dates";
import { itemName } from "@/lib/item-kinds";
import { hasText } from "@/lib/text";
import { HomeFeedbackList } from "@/routes/-HomeFeedbackList";

const responseFilter = z.enum([
	"UNANSWERED",
	"ADDRESSED",
	"DISAGREE",
	"NOT_APPLICABLE",
	"HELPFUL",
	"UNHELPFUL",
]);
const destinationFilter = z.enum(["ON_WORK", "PRACTICE_PAGE"]);
// Shared links can contain unquoted numbers. Keep large work IDs as strings.
const numericFilter = z.union([z.string(), z.int().positive().transform(String)]);
const days = numericFilter.pipe(z.enum(["30", "90", "365"]));
const views = { open: "OPEN", closed: "CLOSED", all: "ALL" } as const;

export const Route = createFileRoute("/_authenticated/home/feedback")({
	validateSearch: z.object({
		view: z.enum(["open", "closed", "all"]).optional().catch(undefined),
		feedback: z.uuid().optional().catch(undefined),
		workspace: z.string().optional().catch(undefined),
		practice: z.string().optional().catch(undefined),
		period: days.optional().catch(undefined),
		work: numericFilter
			.pipe(z.string().regex(/^[1-9][0-9]{0,18}$/u))
			.optional()
			.catch(undefined),
		destination: destinationFilter.optional().catch(undefined),
		response: responseFilter.optional().catch(undefined),
		responded: days.optional().catch(undefined),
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
	const {
		result,
		shown,
		direct,
		selectedOutsideView,
		unavailable,
		available,
		choices,
		work,
		totals,
	} = useArchive();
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
	const complete = result.isSuccess && unavailable.length === 0;
	const update = (next: Partial<typeof search>) => {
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
				status={<FeedbackCardsInfo />}
			/>
			<div className="flex flex-wrap items-center gap-2">
				<SegmentedControl
					aria-label="Feedback state"
					value={view}
					onValueChange={(value) => update({ view: value ?? undefined })}
				>
					<SegmentedControlItem value="open">
						Open {complete ? totals.open : undefined}
					</SegmentedControlItem>
					<SegmentedControlItem value="closed">
						Resolved and closed {complete ? totals.closed : undefined}
					</SegmentedControlItem>
					<SegmentedControlItem value="all">
						All {complete ? totals.total : undefined}
					</SegmentedControlItem>
				</SegmentedControl>
				{available.size > 1 && (
					<Filter
						label="Workspace"
						value={workspaceFilter}
						choices={available}
						onChange={(value) => update({ workspace: value, practice: undefined, work: undefined })}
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
						update({
							practice: choice?.practice,
							workspace: choice?.workspace ?? workspaceFilter,
							work: undefined,
						});
					}}
				/>
				<Filter
					label="All work"
					name="Work"
					value={search.work}
					choices={work}
					onChange={(value) => update({ work: value })}
				/>
				<Filter
					label="All destinations"
					name="Destination"
					value={search.destination}
					choices={
						new Map([
							["ON_WORK", "On the work"],
							["PRACTICE_PAGE", "Practice page"],
						])
					}
					onChange={(value) => update({ destination: destinationFilter.safeParse(value).data })}
				/>
				<Filter
					label="All responses"
					name="Response"
					value={search.response}
					choices={
						new Map([
							["UNANSWERED", "No answer"],
							["ADDRESSED", "I fixed this"],
							["NOT_APPLICABLE", "Does not fit my work"],
							["DISAGREE", "Disagree"],
							["HELPFUL", "Helpful"],
							["UNHELPFUL", "Not helpful"],
						])
					}
					onChange={(value) => update({ response: responseFilter.safeParse(value).data })}
				/>
				<Period label="Prepared" value={period} onChange={(value) => update({ period: value })} />
				<Period
					label="Responded"
					value={search.responded}
					onChange={(value) => update({ responded: value })}
				/>
				{(search.work ??
					search.response ??
					search.destination ??
					period ??
					search.responded ??
					workspaceFilter ??
					practice) !== undefined && (
					<Button
						variant="ghost"
						size="sm"
						onClick={() =>
							update({
								work: undefined,
								response: undefined,
								destination: undefined,
								workspace: undefined,
								practice: undefined,
								period: undefined,
								responded: undefined,
							})
						}
					>
						Clear filters
					</Button>
				)}
			</div>
			<div className="flex flex-wrap items-center justify-between gap-2">
				<p className="text-sm text-muted-foreground">Newest first by date prepared</p>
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
					title="Couldn’t load your feedback"
					error={result.error}
					pending={result.isFetching}
					onRetry={() => {
						void result.refetch();
					}}
				/>
			)}
			{result.isSuccess &&
				unavailable.map(({ slug, name }) => (
					<p key={slug} className="text-sm">
						Couldn’t load feedback for {name}.{" "}
						<Button
							variant="link"
							aria-label={`Retry loading feedback for ${name}`}
							onClick={() => {
								void result.refetch();
							}}
						>
							Retry
						</Button>
					</p>
				))}
			{complete && selected !== undefined && direct === undefined && (
				<p className="text-sm text-muted-foreground">This feedback is no longer listed here.</p>
			)}
			{selectedOutsideView && (
				<Section
					size="label"
					title="Selected feedback"
					description="This card is outside the current list."
				>
					{renderCards([selectedOutsideView])}
				</Section>
			)}
			{complete && shown.length === 0 && (
				<p className="text-sm text-muted-foreground">No feedback matches this view</p>
			)}
			{result.isSuccess &&
				[...groups].map(([key, { heading, cards }]) => (
					<section key={key} className="space-y-2">
						<h2 className="text-sm font-semibold">{heading}</h2>
						{renderCards(cards)}
					</section>
				))}
			{result.hasNextPage && (
				<Button
					variant="outline"
					pending={result.isFetchingNextPage}
					onClick={() => {
						void result.fetchNextPage();
					}}
				>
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
		<Select
			items={[
				{ value: "", label },
				...[...choices].map(([id, title]) => ({ value: id, label: title })),
			]}
			value={value ?? ""}
			onValueChange={requireSelection<string>((id) => onChange(id || undefined))}
		>
			<SelectTrigger aria-label={name ?? label} size="sm">
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-label={name ?? label} />
		</Select>
	);
}

function Period({
	label,
	value,
	onChange,
}: {
	label: string;
	value?: string;
	onChange: (value: z.infer<typeof days> | undefined) => void;
}) {
	return (
		<Filter
			name={label}
			label={`${label} any time`}
			value={value}
			choices={
				new Map([
					["30", `${label} in the last 30 days`],
					["90", `${label} in the last 90 days`],
					["365", `${label} in the last year`],
				])
			}
			onChange={(choice) => onChange(days.safeParse(choice).data)}
		/>
	);
}

function useArchive() {
	const {
		view = "open",
		feedback: selected,
		workspace,
		practice,
		work: workId,
		response,
		destination,
		period,
		responded,
	} = Route.useSearch();
	const [openedAt] = useState(useNow());
	const since = (value: string | undefined) =>
		value === undefined ? undefined : new Date(openedAt - Number(value) * 86_400_000);
	const query = {
		size: 25,
		view: views[view],
		workspace,
		practice,
		work: workId,
		response,
		destination,
		preparedSince: since(period),
		respondedSince: since(responded),
	};
	const [linkedCard, setLinkedCard] = useState(selected);
	const result = useInfiniteQuery({
		...listMyHomeFeedbackInfiniteOptions({ query: { ...query, selected: linkedCard } }),
		initialPageParam: {},
		getNextPageParam: (page) => page.page.nextCursor,
	});
	const pages = result.isError ? [] : (result.data?.pages ?? []);
	const failed = new Map(
		pages.flatMap((page) => page.unavailable.map((entry) => [entry.slug, entry] as const)),
	);
	const scopes = (pages[0]?.scopes ?? []).filter((entry) => !failed.has(entry.workspace.slug));
	const available = new Map(scopes.map((entry) => [entry.workspace.slug, entry.workspace.name]));
	const work = new Map<string, string>();
	const choices = new Map<string, { label: string; workspace: string; practice: string }>();
	const totals = { total: 0, open: 0, closed: 0 };
	const shown = pages
		.flatMap((page) => page.page.content)
		.filter((row) => !failed.has(row.workspace.slug));
	let direct = shown.find((row) => row.feedback.id === selected);
	for (const { workspace: scope, summary } of scopes) {
		if (workspace !== undefined && workspace !== scope.slug) {
			continue;
		}
		totals.total += summary.total;
		totals.open += summary.open;
		totals.closed += summary.closed;
		if (summary.selected && summary.selected.id === selected) {
			direct = { workspace: scope, feedback: summary.selected };
		}
		const name = workspace === undefined && available.size > 1 ? scope.name : undefined;
		for (const item of summary.work) {
			work.set(
				item.id,
				[itemName(item), item.title, item.container, name].filter(hasText).join(" · "),
			);
		}
		for (const entry of summary.practices) {
			choices.set(practiceKey(scope.slug, entry.slug), {
				workspace: scope.slug,
				practice: entry.slug,
				label: name === undefined ? entry.name : `${entry.name} · ${name}`,
			});
		}
	}
	// Keep loaded pages while the reader opens a card. If an answer moves it out of the
	// filter, ask the server for the selected preview so the reader can still undo the answer.
	if (result.isSuccess && selected !== undefined && !direct && linkedCard !== selected) {
		setLinkedCard(selected);
	}
	const selectedOutsideView =
		direct && !shown.some((row) => row.feedback.id === direct.feedback.id) ? direct : undefined;
	return {
		result,
		shown,
		direct,
		selectedOutsideView,
		unavailable: [...failed.values()],
		available,
		choices,
		work,
		totals,
	};
}
