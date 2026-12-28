import { cn } from "cn";
import { ArrowRightIcon, ChevronRightIcon, ClockAlertIcon } from "lucide-react";
import type { ReactNode, ReactElement } from "react";
import type { ReviewFlowHour, ReviewFlowStage } from "@/api/types.gen";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { formatNumber } from "@/lib/numbers";
import { elapsedTime, labels, longerThanUsual, stageTime } from "@/lib/review-flow";

const clock = (date: Date) =>
	date.toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" });

function HourBars({ p, max }: { p: ReviewFlowHour; max: number }) {
	return (
		<span className="flex h-6 flex-1 items-end justify-center gap-px border-b">
			<span
				className="h-(--bar-height) w-1/3 max-w-4 rounded-t-xs bg-muted-foreground/50"
				style={{ "--bar-height": `${(100 * p.arrived) / max}%` }}
			/>
			<span className="flex h-full w-1/3 max-w-4 flex-col justify-end">
				<span
					className="h-(--bar-height) bg-muted-foreground"
					style={{ "--bar-height": `${(100 * p.other) / max}%` }}
				/>
				<span
					className="h-(--bar-height) rounded-t-xs bg-destructive"
					style={{ "--bar-height": `${(100 * p.failed) / max}%` }}
				/>
				<span
					className="h-(--bar-height) bg-foreground/85"
					style={{ "--bar-height": `${(100 * p.finished) / max}%` }}
				/>
			</span>
		</span>
	);
}
function OpenReviews({ pace, scale }: { pace: ReviewFlowHour[]; scale?: number }) {
	const peak = scale ?? Math.max(1, ...pace.map((p) => p.open));
	const line = pace.map((p, i) => [i * 100 + 50, 30 - (28 * p.open) / peak].join(",")).join(" ");
	return (
		<svg aria-hidden className="h-3 w-full" viewBox="0 0 600 32" preserveAspectRatio="none">
			<polygon points={`50,32 ${line} 550,32`} className="fill-foreground/5" />
			<polyline
				points={line}
				fill="none"
				className="stroke-foreground"
				vectorEffect="non-scaling-stroke"
				strokeWidth={1.5}
			/>
		</svg>
	);
}
function History({
	pace,
	growingSince,
	failuresLink,
}: {
	pace: ReviewFlowHour[];
	growingSince?: Date;
	failuresLink?: ReactElement;
}) {
	const total = (key: "arrived" | "finished" | "failed" | "other") =>
		pace.reduce((n, p) => p[key] + n, 0);
	const failed = total("failed");
	const cancelled = total("other");

	const stalled = growingSince != null && pace.slice(-2).every((hour) => hour.finished === 0);
	const max = Math.max(1, ...pace.flatMap((h) => [h.arrived, h.finished, h.failed]));
	const open = pace.at(-1)?.open;
	const first = pace[0];
	const initial = first && first.open - first.arrived + first.finished + first.failed + first.other;
	const levels = initial == null ? [] : [initial, ...pace.map((hour) => hour.open)];
	const peak = Math.max(1, ...levels);
	const series =
		total("arrived") + total("finished") + failed + cancelled > 0
			? [
					{
						label: "Requested",
						value: total("arrived"),
						color: "bg-muted-foreground/50",
						counts: pace.map((h) => h.arrived),
					},
					{
						label: "Completed",
						value: total("finished"),
						color: "bg-foreground/85",
						counts: pace.map((h) => h.finished),
					},
					...(failed > 0
						? [
								{
									label: "Failed",
									value: failed,
									color: "bg-destructive",
									counts: pace.map((h) => h.failed),
								},
							]
						: []),
				]
			: [];
	return (
		<Card size="sm">
			<CardHeader>
				<CardTitle render={<h3>Last 6 hours</h3>} />
			</CardHeader>
			<CardContent className="@container flex flex-1 flex-col">
				<div className="grid flex-1 grid-cols-1 gap-y-2 @2xl:grid-cols-[auto_minmax(0,1fr)] @2xl:items-center @2xl:gap-x-8">
					{series.length > 0 && (
						<>
							<dl className="flex flex-wrap gap-x-6 gap-y-2 @2xl:max-w-72">
								{series.map((s) => (
									<div key={s.label}>
										<dt className="flex items-center gap-1.5 text-xs text-muted-foreground">
											<span className={cn("size-2 rounded-xs", s.color)} />
											{s.label}
										</dt>
										<dd className="text-xl font-semibold tracking-tight">
											{s.label === "Failed" && failuresLink ? (
												<InlineLink render={failuresLink}>
													<span className="sr-only">Failed reviews in the last 6 hours </span>
													{formatNumber(s.value)}
												</InlineLink>
											) : (
												formatNumber(s.value)
											)}
										</dd>
									</div>
								))}
							</dl>
							<div className="flex min-w-0 flex-col">
								<div
									className="flex min-h-16 flex-1 items-end border-b @2xl:h-16 @2xl:flex-none"
									role="group"
									aria-label="Reviews by hour"
								>
									{pace.map((h, i) => {
										const start = clock(h.start);
										const end = clock(new Date(h.start.getTime() + 3_600_000));
										const values = series.map((s) => s.counts[i] ?? 0);
										return (
											<Tooltip key={h.start.toISOString()} toggleable type="description">
												<TooltipTrigger
													className="group relative flex-1 cursor-help self-stretch"
													aria-label={`From ${start} to ${end}`}
												>
													<span
														aria-hidden
														className="absolute inset-0 flex items-end justify-center gap-0.5 rounded-xs group-hover:bg-muted group-focus-visible:ring-2 group-focus-visible:ring-ring"
													>
														{series.map((s, k) => (
															<span
																key={s.label}
																className={cn(
																	"h-(--height) w-1/4 max-w-5 rounded-t-xs",
																	s.color,
																	(values[k] ?? 0) > 0 && "min-h-px",
																)}
																style={{ "--height": `${(100 * (values[k] ?? 0)) / max}%` }}
															/>
														))}
													</span>
												</TooltipTrigger>
												<TooltipContent>
													<div className="font-medium">
														{start} – {end}
													</div>
													<dl className="mt-1 grid grid-cols-[1fr_auto] gap-x-5 text-right tabular-nums">
														{series.map((s, k) => (
															<div key={s.label} className="contents">
																<dt className="text-left">{s.label}</dt>
																<dd>{values[k]?.toLocaleString()}</dd>
															</div>
														))}
														<dt className="text-left">Open at end</dt>
														<dd>{h.open.toLocaleString()}</dd>
														{h.other > 0 && (
															<>
																<dt className="text-left">Cancelled</dt>
																<dd>{formatNumber(h.other)}</dd>
															</>
														)}
													</dl>
												</TooltipContent>
											</Tooltip>
										);
									})}
								</div>
							</div>
						</>
					)}
					{initial != null && open != null && (series.length > 0 || open > 0) && (
						<>
							<div className={cn("space-y-1", stalled && "text-destructive")}>
								<div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1">
									<span className="font-medium">Open reviews</span>
									<span className="inline-flex items-center gap-2 text-lg font-semibold">
										{formatNumber(initial)}
										<ArrowRightIcon aria-hidden className="size-4" />
										<span className="sr-only">to</span>
										{formatNumber(open)}
									</span>
								</div>
								{growingSince && <div className="text-xs">Rising since {clock(growingSince)}</div>}
							</div>
							<svg
								aria-hidden
								className={cn("h-10 w-full", stalled && "text-destructive")}
								preserveAspectRatio="none"
								viewBox="0 0 96 28"
							>
								<polyline
									fill="none"
									stroke="currentColor"
									strokeWidth="1.5"
									vectorEffect="non-scaling-stroke"
									strokeLinejoin="round"
									points={levels.map((n, i) => `${i * 16},${26 - (n * 24) / peak}`).join(" ")}
								/>
							</svg>
						</>
					)}
					<div className="flex justify-between text-xs text-muted-foreground @2xl:col-start-2">
						<span>6 hours ago</span>
						<span>Now</span>
					</div>
				</div>
				{cancelled > 0 && (
					<dl className="mt-3 flex gap-2 border-t pt-3 text-xs">
						<dt>Cancelled</dt>
						<dd>{formatNumber(cancelled)}</dd>
					</dl>
				)}
			</CardContent>
		</Card>
	);
}
type ChartStage = ReviewFlowStage & { delayed?: boolean };

function Stages({ stages, asOf, blocked }: { stages: ChartStage[]; asOf: Date; blocked: boolean }) {
	return (
		<ol
			aria-label="Review stages"
			className="grid overflow-hidden rounded-lg bg-muted/50 @4xl:grid-cols-4"
		>
			{Object.entries(labels).map(([name, label], index) => {
				const stage = stages.find((s) => s.name === name);
				const wait = name === "WAITING";
				const amount = stage?.amount ?? 0;
				const since = stage?.oldest;
				const high = stage?.p90;
				const slow = stage?.delayed ?? (since != null && longerThanUsual(since, asOf, high));
				const stalled = wait && blocked;
				const tone = cn(
					amount === 0 && "text-muted-foreground",
					slow && "text-warning",
					stalled && "text-destructive",
				);
				return (
					<li
						key={name}
						className={cn(
							"relative grid grid-cols-[3rem_minmax(0,1fr)] items-center gap-x-2 gap-y-0.5 px-3 py-3 @4xl:block @4xl:px-5 @4xl:py-4",
							slow && "bg-warning/5",
							stalled && "bg-destructive/5",
						)}
					>
						{index > 0 && (
							<ChevronRightIcon
								aria-hidden
								className="absolute start-7 top-0 z-10 size-4 -translate-y-1/2 rotate-90 text-muted-foreground @4xl:start-0 @4xl:top-1/2 @4xl:-translate-x-1/2 @4xl:rotate-0"
							/>
						)}
						<div
							className={cn(
								"row-span-3 text-center text-2xl font-semibold tracking-tight @4xl:me-2 @4xl:inline-block",
								tone,
							)}
						>
							{formatNumber(amount)}
						</div>
						<span className={cn("inline-flex items-center gap-1 font-medium", tone)}>
							{label}
							{slow && <ClockAlertIcon aria-hidden className="size-3.5" />}
						</span>
						{since && amount > 0 && (
							<div className="text-xs text-pretty @4xl:mt-1">
								{amount > 1 && (
									<span className={slow ? "text-foreground" : "sr-only"}>Longest </span>
								)}
								<span className="font-medium text-foreground">{elapsedTime(since, asOf)}</span>
								{high != null && (
									<span className={slow ? "text-foreground" : "text-muted-foreground"}>
										, usually under <span className="whitespace-nowrap">{stageTime(high)}</span>
									</span>
								)}
							</div>
						)}
					</li>
				);
			})}
		</ol>
	);
}

export function ReviewFlowChart({
	pace,
	stages,
	asOf,
	growingSince,
	blocked = false,
	compact = false,
	scale = 1,
	openScale,
	failuresLink,
	title,
	children,
}: {
	pace: ReviewFlowHour[];
	stages: ChartStage[];
	asOf: Date;
	growingSince?: Date;
	blocked?: boolean;
	compact?: boolean;
	scale?: number;
	openScale?: number;
	failuresLink?: ReactElement;
	title?: ReactNode;
	children?: ReactNode;
}) {
	if (compact) {
		const text = pace
			.map(
				(p) =>
					`${clock(p.start)}: ${p.arrived} requested, ${p.finished} finished, ${p.failed} failed, ${p.other} cancelled, ${p.open} open`,
			)
			.join(". ");
		return (
			<div role="img" aria-label={text} className="w-28">
				<div className="flex gap-1">
					{pace.map((p) => (
						<HourBars key={p.start.getTime()} p={p} max={scale} />
					))}
				</div>
				<OpenReviews pace={pace} scale={openScale} />
			</div>
		);
	}
	const active = stages.some((s) => s.amount > 0);
	return (
		<div className="@container grid min-w-0 gap-4 text-sm tabular-nums">
			{(title != null || active) && (
				<Card size="sm">
					{title != null && (
						<CardHeader>
							<CardTitle render={<h3 className="flex items-center gap-2">{title}</h3>} />
						</CardHeader>
					)}
					{active && (
						<CardContent>
							<Stages stages={stages} asOf={asOf} blocked={blocked} />
						</CardContent>
					)}
				</Card>
			)}
			{children}
			{pace.some((p) => p.arrived + p.finished + p.open + p.failed + p.other > 0) && (
				<History failuresLink={failuresLink} pace={pace} growingSince={growingSince} />
			)}
		</div>
	);
}
