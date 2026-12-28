import type { ReactNode } from "react";

import { cn } from "cn";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { type DateSpan, utcBucketLabel } from "@/components/patterns/metrics/time-buckets";
import { FOCUS_RING } from "@/components/ui/focus";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { Toggle } from "@/components/ui/toggle";
import { formatNumber } from "@/lib/numbers";
import type { ProviderType } from "@/lib/provider/provider-terms";

import { ActionChips } from "./ActionChip";
import { type ActivityOverviewState, weekRows } from "./activity-buckets";
import {
	ACTIVITY_CATEGORIES,
	ACTIVITY_CATEGORY_DEFS,
	type ActivityCategoryDef,
	tallyActions,
} from "./activity-kind-defs";
import { categoryLevel } from "./activity-search";
import { ACTIVITY_TONES } from "./activity-tones";
import { ActivityTiles } from "./ActivityTiles";

export interface ActivityWeekPicker {
	day?: string;
	onChange: (day: string | undefined) => void;
}

interface WeeklySeries {
	label: string;
	caption: ReactNode;
	description?: ReactNode;
	counts: readonly { start: number; count: number | null }[];
	fill: string;
}

export function ActivityWeeklySummary({
	state,
	providerType,
	week,
	showContributions = false,
	categoryLink,
}: {
	state: ActivityOverviewState;
	providerType: ProviderType;
	week: ActivityWeekPicker;
	showContributions?: boolean;
	categoryLink?: (category: (typeof ACTIVITY_CATEGORIES)[number], label: ReactNode) => ReactNode;
}) {
	if (state.status !== "ready" || state.stale) {
		return <ActivityTiles state={state} providerType={providerType} />;
	}
	const series: WeeklySeries[] = ACTIVITY_CATEGORIES.flatMap((category) => {
		const def: ActivityCategoryDef = ACTIVITY_CATEGORY_DEFS[category];
		const Icon = def.icon(providerType);
		const total = def.headline.count(state.overview.tally);
		const label = def.label(providerType);
		const actions = tallyActions(state.overview.tally, def.chips);
		if (total === 0 && actions.length === 0) {
			return [];
		}
		const categoryLabel = (
			<>
				<Icon size={16} className={ACTIVITY_TONES[def.tone].text} />
				{label}
			</>
		);
		return [
			{
				label,
				caption: (
					<>
						{categoryLink ? (
							categoryLink(category, categoryLabel)
						) : (
							<DetailStackLink
								entry={categoryLevel(category)}
								className={cn(
									"inline-flex w-fit items-center gap-1.5 rounded-sm font-medium underline-offset-4 hover:underline",
									FOCUS_RING,
								)}
							>
								{categoryLabel}
							</DetailStackLink>
						)}
						<span className="text-sm text-muted-foreground">
							<strong className="text-xl text-foreground tabular-nums">
								{formatNumber(total)}
							</strong>{" "}
							{def.headline.qualifier}
						</span>
					</>
				),
				description: (
					<>
						{state.previous && (
							<div>
								{comparison(total, def.headline.count(state.previous.tally), state.previous.name)}
							</div>
						)}
						{actions.length > 0 && (
							<ActionChips actions={actions} providerType={providerType} display="labelled" />
						)}
					</>
				),
				counts: weeklyCounts(state.overview.weeks, def.headline.count),
				fill: ACTIVITY_TONES[def.tone].fill,
			},
		];
	});
	if (showContributions && state.overview.tally.contributions > 0) {
		series.unshift({
			label: "Contributions",
			caption: (
				<>
					<span className="text-sm font-medium">Contributions</span>
					<strong className="text-xl tabular-nums">
						{formatNumber(state.overview.tally.contributions)}
					</strong>
				</>
			),
			description:
				state.previous &&
				comparison(
					state.overview.tally.contributions,
					state.previous.tally.contributions,
					state.previous.name,
				),
			counts: weeklyCounts(state.overview.weeks, (tally) => tally.contributions),
			fill: ACTIVITY_TONES.accent.fill,
		});
	}
	return <WeeklyWorkSeries series={series} span={state.span} week={week} />;
}

function comparison(current: number, previous: number, label: string) {
	const change = current - previous;
	const period = label.replace(/^the previous (?<duration>.+)$/u, "the $<duration> before");
	return `${change > 0 ? "+" : ""}${formatNumber(change)} against ${period}`;
}

function weeklyCounts(
	weeks: Parameters<typeof weekRows>[0],
	count: Parameters<typeof weekRows>[1],
) {
	return weekRows(weeks, count).map((row, index) => ({
		...row,
		count: row.count === 0 && weeks[index]?.incomplete === true ? null : row.count,
	}));
}

export function WeeklyWorkSeries({
	series,
	span,
	week,
}: {
	series: readonly WeeklySeries[];
	span: DateSpan;
	week: ActivityWeekPicker;
}) {
	const weeks = series[0]?.counts ?? [];
	if (weeks.length === 0) {
		return null;
	}
	return (
		<div className="space-y-3">
			<p className="text-sm text-muted-foreground">
				Weeks start on Monday (UTC). Each chart has its own scale. Select a week to see its recorded
				work.
			</p>
			<div className="overflow-x-auto rounded-lg border" role="group" aria-label="Work by week">
				<div
					className="min-w-(--weekly-width) divide-y"
					style={{ "--weekly-width": `${Math.max(0, weeks.length - 8) * 14 + 270}px` }}
				>
					{series.map(({ label, caption, description, counts, fill }) => {
						const peak = Math.max(0, ...counts.map(({ count }) => count ?? 0));
						return (
							<div
								key={label}
								className="grid grid-cols-[minmax(7.5rem,10rem)_1fr] items-center gap-x-3 gap-y-1 px-3 py-2 sm:grid-cols-[minmax(9rem,11rem)_1fr_minmax(9rem,11rem)]"
							>
								<div className="flex min-w-0 flex-col">{caption}</div>
								<div
									className="flex h-12 items-stretch gap-0.5"
									role="group"
									aria-label={`${label} by week`}
									title={`Scale 0–${formatNumber(peak)}`}
									// The weekly table gives page tools one selector per week across all series.
									data-agent-hidden=""
								>
									{counts.map(({ start, count }) => {
										const date = new Date(start);
										const day = date.toISOString().slice(0, 10);
										const name = `${utcBucketLabel(date, "WEEK", span)} · ${count === null ? "History unavailable" : formatNumber(count)}`;
										return (
											<Toggle
												key={day}
												title={name}
												aria-label={name}
												variant="chart"
												size="chart"
												pressed={week.day === day}
												onPressedChange={(pressed) => week.onChange(pressed ? day : undefined)}
											>
												{count !== null && (
													<span
														aria-hidden
														className="h-(--week-height) w-full max-w-9 rounded-sm bg-(--week-fill)"
														style={{
															"--week-height": count === 0 ? "1px" : `${(count / peak) * 100}%`,
															"--week-fill": fill,
														}}
													/>
												)}
											</Toggle>
										);
									})}
								</div>
								{description !== undefined && (
									<div className="col-span-2 text-xs text-muted-foreground sm:col-span-1">
										{description}
									</div>
								)}
							</div>
						);
					})}
				</div>
			</div>
			<details className="space-y-2">
				<summary className={cn("w-fit cursor-pointer rounded-sm text-sm font-medium", FOCUS_RING)}>
					Show weekly counts as table
				</summary>
				<Table bordered aria-label="Weekly work counts">
					<TableHeader>
						<TableRow variant="static">
							<TableHead className="sticky left-0 z-10 bg-card">Week (UTC)</TableHead>
							{series.map(({ label, counts }) => (
								<TableHead key={label} numeric>
									{label}
									<span className="block text-xs font-normal text-muted-foreground">
										Scale 0–{formatNumber(Math.max(0, ...counts.map(({ count }) => count ?? 0)))}
									</span>
								</TableHead>
							))}
						</TableRow>
					</TableHeader>
					<TableBody>
						{weeks.map(({ start }, index) => {
							const date = new Date(start);
							const day = date.toISOString().slice(0, 10);
							return (
								<TableRow key={day} variant="static">
									<TableCell className="sticky left-0 z-10 bg-card">
										<Toggle
											pressed={week.day === day}
											onPressedChange={(pressed) => week.onChange(pressed ? day : undefined)}
											variant="outline"
											size="sm"
										>
											{utcBucketLabel(date, "WEEK", span)}
										</Toggle>
									</TableCell>
									{series.map(({ label, counts }) => {
										const count = counts[index]?.count;
										return (
											<TableCell key={label} numeric>
												{count == null ? "Unavailable" : formatNumber(count)}
											</TableCell>
										);
									})}
								</TableRow>
							);
						})}
					</TableBody>
				</Table>
			</details>
		</div>
	);
}
