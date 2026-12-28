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

function Pieces({ pieces, scale }: { pieces: number; scale: number }) {
	return (
		<TableCell className="min-w-24 align-top tabular-nums">
			{formatNumber(pieces)}
			{pieces > 0 && (
				<div className="mt-1 h-1.5 rounded-full bg-muted" aria-hidden>
					<div
						className="h-full w-(--count-width) rounded-full bg-muted-foreground"
						style={{ "--count-width": `${(pieces * 100) / scale}%` } satisfies CSSProperties}
					/>
				</div>
			)}
		</TableCell>
	);
}

export function PrivateFeedbackActivity({ current }: { current: MentoringFeedbackPeriod }) {
	const stages = current.stages.flatMap(({ stage, pieces }) =>
		pieces == null ? [] : [{ stage, pieces }],
	);
	const scale = Math.max(1, ...stages.map(({ pieces }) => pieces));
	const period = periodLabel(current);
	const withheld = stages.length < current.stages.length;
	return (
		<Section
			title="Private feedback delivery · Last complete week"
			id="private-delivery"
			description={`${period} (UTC). Feedback prepared that week for practice pages and conversations.`}
		>
			{stages.length > 0 && (
				<Table aria-label="Private feedback in the last complete week" className="table-fixed">
					<TableHeader>
						<TableRow>
							<TableHead scope="col">Stage</TableHead>
							<TableHead scope="col">Feedback</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{stages.map((row) => (
							<TableRow key={row.stage}>
								<TableHead scope="row" className="whitespace-normal">
									{STAGE_LABELS[row.stage]}
								</TableHead>
								<Pieces pieces={row.pieces} scale={scale} />
							</TableRow>
						))}
					</TableBody>
				</Table>
			)}
			{withheld && (
				<p className="text-sm text-muted-foreground">
					{stages.length === 0 ? "Counts are withheld" : "Some counts are withheld"} to protect
					small groups.
				</p>
			)}
			{current.withholdingReasons.length > 0 && (
				<Table aria-label="Why private feedback was withheld" className="table-fixed">
					<TableHeader>
						<TableRow>
							<TableHead scope="col">Reason</TableHead>
							<TableHead scope="col">Feedback</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{current.withholdingReasons.map((row) => (
							<TableRow key={row.reason}>
								<TableHead scope="row" className="whitespace-normal">
									{row.description}
								</TableHead>
								<TableCell>{formatNumber(row.count)}</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			)}
		</Section>
	);
}
