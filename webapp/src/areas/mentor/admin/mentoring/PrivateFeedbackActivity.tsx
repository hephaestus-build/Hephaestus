import type { CSSProperties } from "react";

import type { MentoringFeedbackPeriod, MentoringFeedbackStage } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { formatUtcDayRange } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";

const STAGE_LABELS = {
	PREPARED: "Prepared",
	SENT: "Sent",
	WITHHELD: "Withheld or failed",
} satisfies Record<MentoringFeedbackStage, string>;

function periodLabel(period: MentoringFeedbackPeriod) {
	return formatUtcDayRange(period.from, new Date(period.to.getTime() - 1));
}

function Pieces({ pieces, scale }: { pieces: number | undefined; scale: number }) {
	return (
		<TableCell className="min-w-24 align-top tabular-nums">
			{pieces == null ? (
				<span className="text-muted-foreground">
					<span className="sr-only">Count withheld</span>
					<span aria-hidden>—</span>
				</span>
			) : (
				<>
					{formatNumber(pieces)}
					{pieces > 0 && (
						<div className="mt-1 h-1.5 rounded-full bg-muted" aria-hidden>
							<div
								className="h-full w-(--count-width) rounded-full bg-primary"
								style={{ "--count-width": `${(pieces * 100) / scale}%` } satisfies CSSProperties}
							/>
						</div>
					)}
				</>
			)}
		</TableCell>
	);
}

export function PrivateFeedbackActivity({
	current,
	previous,
}: {
	current: MentoringFeedbackPeriod;
	previous: MentoringFeedbackPeriod;
}) {
	const scale = Math.max(
		1,
		...[current, previous].flatMap((period) => period.stages.map((row) => row.pieces ?? 0)),
	);
	const previousByStage = new Map(previous.stages.map((row) => [row.stage, row.pieces]));
	const reasons = new Set(
		[current, previous].flatMap((period) => period.withholdingReasons.map((row) => row.reason)),
	);
	return (
		<Section
			title="Private feedback delivery"
			id="private-delivery"
			description="Counts feedback prepared in each complete UTC week and sent by its end."
		>
			<Table aria-label="Private feedback across two complete weeks" className="table-fixed">
				<TableHeader>
					<TableRow>
						<TableHead scope="col">Stage</TableHead>
						<TableHead scope="col" className="whitespace-normal">
							{periodLabel(current)}
						</TableHead>
						<TableHead scope="col" className="whitespace-normal">
							{periodLabel(previous)}
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					{current.stages.map((row) => (
						<TableRow key={row.stage}>
							<TableHead scope="row" className="whitespace-normal">
								{STAGE_LABELS[row.stage]}
							</TableHead>
							<Pieces pieces={row.pieces} scale={scale} />
							<Pieces pieces={previousByStage.get(row.stage)} scale={scale} />
						</TableRow>
					))}
				</TableBody>
			</Table>
			<p className="text-sm text-muted-foreground">
				Counts cover practice pages and conversations. A dash means a count is withheld to protect a
				small group.
			</p>
			{reasons.size > 0 && (
				<Table aria-label="Why private feedback was withheld" className="table-fixed">
					<TableHeader>
						<TableRow>
							<TableHead scope="col">Reason</TableHead>
							<TableHead scope="col" className="whitespace-normal">
								{periodLabel(current)}
							</TableHead>
							<TableHead scope="col" className="whitespace-normal">
								{periodLabel(previous)}
							</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{[...reasons].map((reason) => {
							const now = current.withholdingReasons.find((row) => row.reason === reason);
							const before = previous.withholdingReasons.find((row) => row.reason === reason);
							return (
								<TableRow key={reason}>
									<TableHead scope="row" className="whitespace-normal">
										{now?.description ?? before?.description}
									</TableHead>
									<TableCell>{now === undefined ? "—" : formatNumber(now.count)}</TableCell>
									<TableCell>{before === undefined ? "—" : formatNumber(before.count)}</TableCell>
								</TableRow>
							);
						})}
					</TableBody>
				</Table>
			)}
		</Section>
	);
}
