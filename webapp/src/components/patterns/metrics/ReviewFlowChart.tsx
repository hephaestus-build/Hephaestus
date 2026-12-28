import { ClockIcon, ClipboardCheckIcon, MessagesSquareIcon, PackageOpenIcon } from "lucide-react";
import type { ReviewFlowHour, ReviewFlowStage } from "@/api/types.gen";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { elapsedTime, labels, stageTime } from "@/lib/review-flow";

const steps: Record<string, typeof ClockIcon> = {
	WAITING: ClockIcon,
	PREPARING: PackageOpenIcon,
	REVIEW: ClipboardCheckIcon,
	FEEDBACK: MessagesSquareIcon,
};
const clock = (date: Date) =>
	date.toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" });

function HourBars({
	p,
	max,
	compact = false,
}: {
	p: ReviewFlowHour;
	max: number;
	compact?: boolean;
}) {
	return (
		<span
			className={
				compact
					? "flex h-6 flex-1 items-end justify-center gap-px border-b"
					: "flex h-14 w-full items-end justify-center gap-1 border-b"
			}
		>
			<span
				className="h-(--bar-height) w-1/3 max-w-4 rounded-t-xs bg-foreground"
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
					className="h-(--bar-height) bg-success"
					style={{ "--bar-height": `${(100 * p.finished) / max}%` }}
				/>
			</span>
		</span>
	);
}
function Pace({ pace, growingSince }: { pace: ReviewFlowHour[]; growingSince?: Date }) {
	const max = Math.max(1, ...pace.flatMap((p) => [p.arrived, p.finished + p.failed + p.other]));
	const peak = Math.max(1, ...pace.map((p) => p.open));
	const total = (key: "arrived" | "finished" | "failed" | "other") =>
		pace.reduce((n, p) => p[key] + n, 0);
	const line = pace.map((p, i) => [i * 100 + 50, 30 - (28 * p.open) / peak].join(",")).join(" ");
	return (
		<div className="min-w-0">
			<div className="flex flex-wrap items-center justify-between gap-1 text-xs text-muted-foreground">
				<span>Last 6 hours</span>
				{(
					[
						["arrived", "Requested", "bg-foreground"],
						["finished", "Finished", "bg-success"],
						["failed", "Failed", "bg-destructive"],
						["other", "Cancelled", "bg-muted-foreground"],
					] as const
				).map(([key, title, tone]) =>
					(key === "failed" || key === "other") && total(key) === 0 ? null : (
						<span key={key} className="inline-flex items-center gap-1">
							<span className={`size-2 rounded-xs ${tone}`} />
							{title}
							<b className="ms-0.5 text-sm text-foreground">{total(key).toLocaleString()}</b>
						</span>
					),
				)}
			</div>
			<div role="group" aria-label="Reviews by hour" className="relative mt-2 flex">
				{pace.map((p) => (
					<Tooltip key={p.start.toISOString()} toggleable type="description">
						<TooltipTrigger
							className="group min-w-0 flex-1"
							aria-label={`${clock(p.start)} · ${p.arrived} requested, ${p.finished} finished, ${
								p.failed
							} failed, ${p.other} cancelled, ${p.open} open`}
						>
							<span className="flex w-full flex-col items-center rounded-xs group-hover:bg-muted group-focus-visible:ring-2 group-focus-visible:ring-ring">
								<HourBars p={p} max={max} />
								<span className="mt-10 text-xs font-medium">{p.open.toLocaleString()}</span>
							</span>
						</TooltipTrigger>
						<TooltipContent>
							<div className="font-medium">
								{clock(p.start)} – {clock(new Date(p.start.getTime() + 3_600_000))}
							</div>
							<dl className="grid grid-cols-[1fr_auto] gap-x-4">
								<dt>Requested</dt>
								<dd>{p.arrived}</dd>
								<dt>Finished, including partial</dt>
								<dd>{p.finished}</dd>
								<dt>Failed</dt>
								<dd>{p.failed}</dd>
								<dt>Cancelled</dt>
								<dd>{p.other}</dd>
								<dt>Open at end</dt>
								<dd>{p.open}</dd>
							</dl>
						</TooltipContent>
					</Tooltip>
				))}
				<svg
					aria-hidden
					className="pointer-events-none absolute top-15 h-8 w-full"
					viewBox="0 0 600 32"
					preserveAspectRatio="none"
				>
					<polygon points={`50,32 ${line} 550,32`} className="fill-foreground/5" />
					<polyline
						points={line}
						fill="none"
						className="stroke-foreground"
						vectorEffect="non-scaling-stroke"
						strokeWidth={1.5}
					/>
				</svg>
			</div>
			<div className="mt-1 flex justify-between text-xs text-muted-foreground">
				<span>Open after each hour</span>
				{growingSince && <span>Rising since {clock(growingSince)}</span>}
				<span>Now</span>
			</div>
		</div>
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
}: {
	pace: ReviewFlowHour[];
	stages: ReviewFlowStage[];
	asOf: Date;
	growingSince?: Date;
	blocked?: boolean;
	compact?: boolean;
	scale?: number;
}) {
	if (compact) {
		const text = pace
			.map(
				(p) =>
					`${clock(p.start)}: ${p.arrived} requested, ${p.finished} finished, ${p.failed} failed, ${p.other} cancelled, ${p.open} open`,
			)
			.join(". ");
		return (
			<div role="img" aria-label={text} className="flex w-28 gap-1">
				{pace.map((p) => (
					<HourBars key={p.start.getTime()} compact p={p} max={scale} />
				))}
			</div>
		);
	}
	const peak = Math.max(1, ...stages.map((s) => s.amount));
	const since = (date: Date) => elapsedTime(date, asOf);
	return (
		<div className="grid items-start gap-x-10 gap-y-4 text-sm tabular-nums @4xl:grid-cols-[minmax(0,1fr)_minmax(0,1.3fr)]">
			<Pace pace={pace} growingSince={growingSince} />
			<div className="grid grid-cols-[minmax(0,1fr)_auto_auto_auto] items-center gap-x-2 gap-y-2 @sm:gap-x-4">
				<div className="contents text-xs text-muted-foreground">
					<span>Stage</span>
					<span className="text-right">Now</span>
					<span className="text-right">Longest</span>
					<Tooltip toggleable type="description">
						<TooltipTrigger className="text-right">
							<span className="underline decoration-dotted underline-offset-4">90% within</span>
						</TooltipTrigger>
						<TooltipContent>
							Time for 9 in 10 successful first attempts over the last 30 days.
						</TooltipContent>
					</Tooltip>
				</div>
				{stages.map((s) => {
					const Step = steps[s.name] ?? ClipboardCheckIcon;
					const wait = s.name === "WAITING";
					const { amount, oldest } = s;
					const over =
						oldest != null &&
						((wait && blocked) ||
							(s.p90 != null && asOf.getTime() - oldest.getTime() > 1000 * s.p90));
					return (
						<div className="col-span-full grid grid-cols-subgrid items-center gap-y-1" key={s.name}>
							<span className="flex items-center gap-2 wrap-anywhere">
								<Step aria-hidden className="hidden size-4 text-muted-foreground @sm:block" />
								{labels[s.name]}
							</span>
							<b className={over ? "text-right text-warning" : "text-right"}>
								{amount.toLocaleString()}
							</b>
							<span className={over ? "text-right font-semibold text-warning" : "text-right"}>
								{oldest ? since(oldest) : "—"}
							</span>
							<span className="text-right text-muted-foreground">
								{s.p90 == null ? "—" : stageTime(s.p90)}
							</span>
							<span className="col-span-full h-1 rounded-full bg-muted">
								<span
									className={
										over
											? "block h-full w-(--share) rounded-full bg-warning"
											: "block h-full w-(--share) rounded-full bg-muted-foreground"
									}
									style={{ "--share": `${(100 * amount) / peak}%` }}
								/>
							</span>
						</div>
					);
				})}
			</div>
		</div>
	);
}
