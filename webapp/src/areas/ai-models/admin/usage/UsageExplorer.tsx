import { Link } from "@tanstack/react-router";
import { useState, type ReactNode } from "react";
import {
	REVIEW_RANGE_OPTIONS,
	type ReviewRange,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { SettingGroup } from "@/components/patterns/forms/SettingGroup";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Meter } from "@/components/ui/meter";
import {
	Select,
	SelectTrigger,
	SelectValue,
	SelectContent,
	SelectItem,
	requireSelection,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableHead,
	TableHeader,
	TableBody,
	TableCell,
	TableRow,
} from "@/components/ui/table";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import {
	breakdown,
	cacheShare,
	dimensions,
	dollars,
	formatUnit,
	units,
	type Dimension,
	type Unit,
	type UsagePeriod,
	type ReviewCharge,
} from "./usage-breakdown";
import { formatMonthLabel } from "./usage-utils";

export interface UsageExplorerProps {
	children?: ReactNode;
	numbers?: ReactNode;
	month: string;
	range?: ReviewRange;
	onRangeChange: (range: ReviewRange | undefined) => void;
	state: PanelState<UsagePeriod>;
	previous?: UsagePeriod;
	reviewList: (charges: ReviewCharge[]) => ReactNode;
}
const percent = (value: number) =>
	`${value.toLocaleString("en-US", { maximumFractionDigits: 1 })}%`;

function Choice<T extends string>({
	name,
	options,
	value,
	change,
}: {
	name: string;
	options: { label: string; value: T }[];
	value: T;
	change: (value: T) => void;
}) {
	return (
		<Select<T> items={options} value={value} onValueChange={requireSelection(change)}>
			<SelectTrigger aria-label={name}>
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-label={name}>
				{options.map((option) => (
					<SelectItem key={option.value} value={option.value}>
						{option.label}
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	);
}

export function UsageExplorer({
	children,
	numbers,
	state,
	previous,
	range,
	month,
	onRangeChange,
	reviewList,
}: UsageExplorerProps) {
	const [unit, setUnit] = useState<Unit>("AI spend");
	const [dimension, setDimension] = useState<Dimension>("Purpose");
	const [selected, setSelected] = useState<string>();

	const options = units.filter(
		(value) => value !== "Run time" || (state.status === "ready" && state.days != null),
	);
	const showUnit = options.find((value) => value === unit) ?? "AI spend";
	const group = showUnit === "Run time" ? "Purpose" : dimension;
	return (
		<section aria-label="Resources" className="min-w-0 space-y-4">
			<div className="flex flex-wrap items-center justify-between gap-2">
				<h2 className="text-lg font-semibold">Resources</h2>
				<div className="flex flex-wrap gap-2">
					<Choice
						name="Period"
						value={range ?? "month"}
						options={[
							{ value: "month" as const, label: formatMonthLabel(month) },
							...REVIEW_RANGE_OPTIONS.map(({ value, label }) => ({ value, label })),
						]}
						change={(value) => onRangeChange(value === "month" ? undefined : value)}
					/>
					<Choice
						name="Measure"
						value={showUnit}
						options={options.map((value) => ({ value, label: value }))}
						change={(value) => {
							setUnit(value);
							setSelected(undefined);
						}}
					/>
					{showUnit !== "Run time" && (
						<Choice
							name="Group by"
							value={group}
							options={dimensions.map((value) => ({ value, label: `By ${value.toLowerCase()}` }))}
							change={(value) => {
								setDimension(value);
								setSelected(undefined);
							}}
						/>
					)}
				</div>
			</div>
			{state.status === "error" && (
				<QueryErrorAlert title="We could not load resources" {...state} />
			)}
			{state.status === "loading" && <Skeleton className="h-64 w-full" />}
			{state.status === "ready" && (
				<ResourceDetails
					budget={children}
					numbers={numbers}
					period={state}
					previous={previous}
					dimension={group}
					unit={showUnit}
					selected={selected}
					onSelect={setSelected}
					reviewList={reviewList}
				/>
			)}
			{state.status !== "ready" && children}
		</section>
	);
}

function reviewTitle(name: string) {
	return name === "Reviews" ? "All reviews" : `Reviews · ${name}`;
}
function signedChange(delta: number, format: (value: number) => string) {
	if (delta === 0) {
		return format(0);
	}
	return (delta > 0 ? "+" : "−") + format(Math.abs(delta));
}

function ResourceDetails({
	budget,
	numbers,
	period,
	previous,
	dimension,
	unit,
	selected,
	onSelect,
	reviewList,
}: {
	budget?: ReactNode;
	numbers?: ReactNode;
	period: UsagePeriod;
	previous?: UsagePeriod;
	dimension: Dimension;
	unit: Unit;
	selected?: string;
	onSelect: (name?: string) => void;
	reviewList: UsageExplorerProps["reviewList"];
}) {
	const { usage } = period;
	const { parts, total, buckets, timeline, colors, cache, allReviews, failed, cancelled } =
		breakdown(period, unit, dimension);
	const earlier =
		previous &&
		!previous.usage.partialHistory &&
		!usage.partialHistory &&
		(unit !== "Run time" || previous.days)
			? breakdown(previous, unit, dimension)
			: undefined;
	const before = new Map(earlier?.parts.map((row) => [row.name, row]));
	const focused = parts.find((row) => row.name === selected);
	const charges = focused?.charges ?? allReviews;
	const share = cacheShare(usage.models);
	const incomplete = unit === "AI spend" && usage.totals.some((row) => row.unmeasured > 0);
	const format = (amount: number) => formatUnit(unit, amount);
	return (
		<>
			<div className="flex flex-wrap items-baseline gap-x-3">
				<strong className="text-2xl font-semibold tabular-nums">
					{(incomplete && total === 0) || !parts.some((part) => part.measured)
						? "—"
						: format(total)}
				</strong>
				<span className="text-sm text-muted-foreground">
					{incomplete ? "Measured AI spend" : unit}
				</span>
				{usage.partialHistory && (
					<span className="text-sm text-muted-foreground">Earlier records may have expired.</span>
				)}
			</div>
			{timeline && buckets.length > 0 && (
				<BucketBars
					large
					inspectable
					bucket={timeline.bucket}
					span={timeline}
					name={unit}
					rows={buckets}
					formatValue={format}
					fill="var(--color-muted-foreground)"
					withheldLabel="Unavailable"
				/>
			)}
			{parts.length === 0 ? (
				<p className="text-sm text-muted-foreground">No usage recorded for this period.</p>
			) : (
				<Table
					containerClassName="@container/resources"
					className="@max-2xl/resources:block"
					aria-label={`${unit} by ${dimension.toLowerCase()}`}
				>
					<TableHeader className="@max-2xl/resources:sr-only">
						<TableRow>
							<TableHead scope="col">{dimension}</TableHead>
							<TableHead scope="col" numeric>
								{unit}
							</TableHead>
							<TableHead scope="col" numeric>
								Share
							</TableHead>
							{earlier && (
								<TableHead scope="col" numeric>
									Change from previous period
								</TableHead>
							)}
							{unit !== "Run time" && (
								<TableHead scope="col" numeric>
									Reviews
								</TableHead>
							)}
							{unit === "AI spend" && (
								<TableHead scope="col" numeric>
									Cost per review
								</TableHead>
							)}
						</TableRow>
					</TableHeader>
					<TableBody className="@max-2xl/resources:block">
						{parts.map((row, index) => {
							const prior = before.get(row.name);
							const delta = row.value - (prior?.value ?? 0);
							const comparable =
								row.measured &&
								!row.incomplete &&
								prior?.incomplete !== true &&
								prior?.measured !== false;
							return (
								<TableRow
									key={row.name}
									variant="static"
									className="@max-2xl/resources:grid @max-2xl/resources:grid-cols-3 @max-2xl/resources:items-baseline"
								>
									<TableHead
										scope="row"
										variant="body"
										className="min-w-32 wrap-anywhere @max-2xl/resources:col-span-full @max-2xl/resources:whitespace-normal"
									>
										<span className="flex items-center gap-2">
											<span
												aria-hidden
												className="size-2.5 shrink-0 rounded-xs bg-(--key-fill)"
												style={{ "--key-fill": colors[index] ?? "var(--color-border)" }}
											/>
											{row.name}
										</span>
									</TableHead>
									<TableCell
										numeric
										className="@max-2xl/resources:col-span-2 @max-2xl/resources:text-left"
									>
										{!row.measured || (row.incomplete && row.value === 0) ? "—" : format(row.value)}
									</TableCell>
									<TableCell numeric>
										{total > 0 && row.measured ? (
											<span className="flex items-center justify-end gap-3">
												<Meter
													className="hidden w-24 @2xl/resources:flex"
													aria-label={`${row.name} share`}
													value={row.value}
													max={total}
												/>
												{percent((row.value * 100) / total)}
											</span>
										) : (
											"—"
										)}
									</TableCell>
									{earlier && (
										<TableCell numeric className="@max-2xl/resources:text-left">
											<span
												aria-hidden
												className="hidden text-xs text-muted-foreground @max-2xl/resources:block"
											>
												Change
											</span>
											{comparable ? signedChange(delta, format) : "—"}
										</TableCell>
									)}
									{unit !== "Run time" && (
										<TableCell numeric>
											<span
												aria-hidden
												className="hidden text-xs text-muted-foreground @max-2xl/resources:block"
											>
												Reviews
											</span>
											{row.charges.length > 0 ? (
												<Button
													variant="link"
													size="sm"
													aria-label={`Show ${formatNumber(row.charges.length)} ${row.charges.length === 1 ? "review" : "reviews"} for ${row.name}`}
													onClick={() => onSelect(row.name)}
												>
													{formatNumber(row.charges.length)}
												</Button>
											) : (
												"—"
											)}
										</TableCell>
									)}
									{unit === "AI spend" && (
										<TableCell numeric>
											<span
												aria-hidden
												className="hidden text-xs text-muted-foreground @max-2xl/resources:block"
											>
												Per review
											</span>
											{row.average === undefined ? "—" : dollars(row.average)}
										</TableCell>
									)}
								</TableRow>
							);
						})}
					</TableBody>
				</Table>
			)}
			{unit === "AI spend" && (failed > 0 || cancelled > 0) && (
				<dl className="flex flex-wrap gap-x-8 gap-y-2 text-sm tabular-nums">
					<div className="flex gap-2">
						<dt>Failed runs</dt>
						<dd className="font-medium">{dollars(failed)}</dd>
					</div>
					<div className="flex gap-2">
						<dt>Cancelled runs</dt>
						<dd className="font-medium">{dollars(cancelled)}</dd>
					</div>
				</dl>
			)}
			{budget}
			{unit !== "Run time" && charges.length > 0 && (
				<div className="space-y-2 pt-3">
					<div className="flex flex-wrap items-baseline justify-between gap-2">
						<h3 className="font-semibold">
							{focused ? reviewTitle(focused.name) : "Most expensive reviews"}
						</h3>
						{focused && (
							<Button variant="ghost" size="sm" onClick={() => onSelect(undefined)}>
								Clear filter
							</Button>
						)}
					</div>
					<ReviewList
						key={JSON.stringify([dimension, selected, unit])}
						charges={charges}
						renderRows={reviewList}
					/>
				</div>
			)}
			{(numbers != null || (share !== null && timeline)) && (
				<SettingGroup title="Usage details" titleHidden className="border-y">
					{numbers}
					{share !== null && timeline && (
						<Collapsible>
							<CollapsibleSummary>{percent(share)} of input came from cache</CollapsibleSummary>
							<CollapsibleContent>
								<BucketBars
									inspectable
									name="Cache read share"
									formatValue={percent}
									rows={cache}
									bucket={timeline.bucket}
									span={timeline}
									scaleMax={100}
									fill="var(--color-muted-foreground)"
									withheldLabel="No input recorded"
								/>
							</CollapsibleContent>
						</Collapsible>
					)}
				</SettingGroup>
			)}
		</>
	);
}

function ReviewList({
	charges,
	renderRows,
}: {
	charges: ReviewCharge[];
	renderRows: UsageExplorerProps["reviewList"];
}) {
	const [limit, setLimit] = useState(5);
	return (
		<>
			{renderRows(charges.slice(0, limit))}
			{charges.length > limit && (
				<Button size="sm" variant="outline" onClick={() => setLimit(limit + 5)}>
					Show more reviews
				</Button>
			)}
		</>
	);
}

export function ReviewCosts({
	workspaceSlug,
	charges,
	titles,
}: {
	workspaceSlug: string;
	charges: ReviewCharge[];
	titles: ReadonlyMap<string, string>;
}) {
	return (
		<ul className="divide-y text-sm">
			{charges.map((row) => (
				<li key={row.id} className="flex items-baseline justify-between gap-3 py-2">
					<Link
						to="/w/$workspaceSlug/admin/practices/reviews"
						params={{ workspaceSlug }}
						search={{ reviewId: row.id, selected: true }}
						className="wrap-anywhere underline-offset-4 hover:underline"
					>
						{titles.get(row.id) ?? "Open review"}
					</Link>
					<span className="shrink-0 tabular-nums">
						{row.incomplete && row.cost === 0
							? "Unavailable"
							: dollars(row.cost) + (row.incomplete ? " measured" : "")}
					</span>
				</li>
			))}
		</ul>
	);
}
