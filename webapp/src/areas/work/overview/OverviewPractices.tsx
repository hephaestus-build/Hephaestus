import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { isVisibleReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";

import { cn } from "cn";

import { PlaceName } from "./OverviewPlaceTables";
import { OverviewWork } from "./OverviewWork";
import type { OverviewLinks, OverviewPractices as Practices } from "./work-overview";

export interface OverviewPracticesProps extends Pick<OverviewLinks, "problemsLink" | "itemLink"> {
	practices: Practices;
	/** The heading of the comparison: "Previous 30 days". */
	previous: string;
	/** How many of the newest problems to list under the table. */
	newest?: number;
}

const SHADES = ["bg-chart-3/10", "bg-chart-3/20", "bg-chart-3/35", "bg-chart-3/50"] as const;

/**
 * What the reviews of Hephaestus found: the open problems by practice down and by repository or
 * project across. A dark cell is where one practice and one repository meet often, which is what
 * a team talks about. A cell opens its problems, and the newest ones stand under the table with
 * the file and line. No cell and no row is a person.
 */
export function OverviewPractices({
	practices,
	previous,
	newest = 3,
	problemsLink,
	itemLink,
}: OverviewPracticesProps) {
	const { places, rows } = practices;
	const peak = Math.max(
		1,
		...rows.flatMap((row) => [row.elsewhere, ...places.map((place) => row.open[place.key] ?? 0)]),
	);
	const hasElsewhere = rows.some((row) => row.elsewhere > 0);
	const hasFixed = rows.some((row) => row.fixed !== undefined);
	const hasBefore = rows.some((row) => row.fixedBefore !== undefined);
	const projects = places.every(
		({ reference }) => isVisibleReference(reference) && reference.origin.provider === "GITLAB",
	);
	const other = projects && places.length > 0 ? "Other projects" : "Other repositories";
	return (
		<div className="space-y-3">
			<Table aria-label="Open problems by practice">
				<TableHeader>
					<TableRow variant="static">
						<TableHead pinned>Practice</TableHead>
						{places.map((place) => (
							<TableHead key={place.key} numeric>
								<span className="inline-block max-w-32 truncate align-bottom">
									<PlaceName reference={place.reference} />
								</span>
							</TableHead>
						))}
						{hasElsewhere && (
							<TableHead numeric className="whitespace-normal">
								{other}
							</TableHead>
						)}
						<TableHead numeric>Open</TableHead>
						{hasFixed && <TableHead numeric>Fixed</TableHead>}
						{hasBefore && (
							<TableHead numeric>
								Fixed in {previous.charAt(0).toLowerCase()}
								{previous.slice(1)}
							</TableHead>
						)}
					</TableRow>
				</TableHeader>
				<TableBody>
					{rows.map((row) => {
						let open = row.elsewhere;
						for (const place of places) {
							open += row.open[place.key] ?? 0;
						}
						return (
							<TableRow key={row.key} variant="static">
								<TableCell pinned>
									<span className="block max-w-56 min-w-32 font-medium whitespace-normal">
										<InlineLink tone="inherit" render={problemsLink?.(`practice=${row.key}`)}>
											{row.name}
										</InlineLink>
									</span>
								</TableCell>
								{places.map((place) => (
									<TableCell key={place.key} numeric>
										<Cell
											count={row.open[place.key] ?? 0}
											peak={peak}
											link={problemsLink?.(`practice=${row.key}&place=${place.key}&state=open`)}
										/>
									</TableCell>
								))}
								{hasElsewhere && (
									<TableCell numeric>
										<Cell count={row.elsewhere} peak={peak} link={undefined} />
									</TableCell>
								)}
								<TableCell numeric>
									<span className="font-semibold">
										<InlineLink
											tone="inherit"
											render={
												open > 0 ? problemsLink?.(`practice=${row.key}&state=open`) : undefined
											}
										>
											{formatNumber(open)}
										</InlineLink>
									</span>
								</TableCell>
								{hasFixed && (
									<TableCell numeric>
										{row.fixed !== undefined && (
											<InlineLink
												tone="count"
												render={
													row.fixed > 0
														? problemsLink?.(`practice=${row.key}&state=repaired`)
														: undefined
												}
											>
												{formatNumber(row.fixed)}
											</InlineLink>
										)}
									</TableCell>
								)}
								{hasBefore && (
									<TableCell numeric className="text-muted-foreground">
										{row.fixedBefore === undefined ? "" : formatNumber(row.fixedBefore)}
									</TableCell>
								)}
							</TableRow>
						);
					})}
				</TableBody>
			</Table>
			{practices.newest.length > 0 && (
				<ul className="space-y-1.5 text-sm">
					{practices.newest.slice(0, newest).map((problem) => (
						<li key={problem.key} className="flex flex-wrap items-baseline gap-x-2">
							<span className="text-muted-foreground">{problem.practice}</span>
							<span className="min-w-0">
								<OverviewWork item={problem.item} at={problem.part?.at} itemLink={itemLink} />
							</span>
							{problem.part !== undefined && (
								<code className="text-xs text-muted-foreground">{problem.part.label}</code>
							)}
							<span className="text-xs whitespace-nowrap text-muted-foreground">
								<RelativeTime value={problem.foundAt} />
							</span>
						</li>
					))}
				</ul>
			)}
			{practices.reviewed !== undefined && (
				<p className="text-xs text-muted-foreground">
					Hephaestus reviewed{" "}
					<span className="font-medium text-foreground tabular-nums">
						{formatNumber(practices.reviewed.count)}
					</span>{" "}
					of {formatNumber(practices.reviewed.of)}{" "}
					{practices.reviewed.of === 1 ? practices.reviewed.noun.one : practices.reviewed.noun.many}
				</p>
			)}
		</div>
	);
}

function Cell({
	count,
	peak,
	link,
}: {
	count: number;
	peak: number;
	link: ReturnType<NonNullable<OverviewLinks["problemsLink"]>>;
}) {
	if (count === 0) {
		return <span className="sr-only">0</span>;
	}
	const shade = SHADES[Math.min(SHADES.length - 1, Math.ceil((count / peak) * SHADES.length) - 1)];
	return (
		<span className={cn("inline-block min-w-9 rounded-sm px-2 py-0.5 text-center", shade)}>
			<InlineLink tone="inherit" render={link}>
				{formatNumber(count)}
			</InlineLink>
		</span>
	);
}
