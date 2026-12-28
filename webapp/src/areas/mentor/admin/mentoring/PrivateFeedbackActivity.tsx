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
import { andList } from "@/lib/text";

const STAGE_VERBS = {
	PREPARED: "prepared",
	SENT: "sent",
	WITHHELD: "withheld or could not send",
} satisfies Record<MentoringFeedbackStage, string>;

function periodLabel(period: MentoringFeedbackPeriod) {
	return formatUtcDayRange(period.from, new Date(period.to.getTime() - 1));
}

export function PrivateFeedbackActivity({ current }: { current: MentoringFeedbackPeriod }) {
	const stages = current.stages.flatMap(({ stage, pieces }) =>
		pieces == null ? [] : [{ stage, pieces }],
	);
	const figures = andList.format(
		stages.map(({ stage, pieces }) => `${STAGE_VERBS[stage]} ${formatNumber(pieces)}`),
	);
	const unit = stages.at(-1)?.pieces === 1 ? "piece" : "pieces";
	const period = periodLabel(current);
	const withheld = stages.length < current.stages.length;
	return (
		<Section
			title="Private feedback delivery · Last complete week"
			id="private-delivery"
			description={`${period} (UTC). Feedback prepared that week for practice pages and conversations.`}
		>
			{stages.length > 0 && (
				<p className="text-sm">
					Hephaestus {figures} {unit} of private feedback.
				</p>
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
