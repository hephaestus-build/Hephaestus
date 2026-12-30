import type { SlackOptOut } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
	TableSkeleton,
} from "@/components/ui/table";
import { formatDate } from "@/lib/dates";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

export interface SlackOptOutsCardProps {
	optOuts: readonly SlackOptOut[];
	state: RetainedReadState;
}

/** The people whose Slack messages Hephaestus does not read. */
export function SlackOptOutsCard({ optOuts, state }: SlackOptOutsCardProps) {
	return (
		<Card>
			<CardHeader>
				<CardTitle render={<h2>Excluded Slack senders</h2>} />
				<CardDescription>
					Hephaestus skips messages from these people in all monitored channels. Each person can
					allow future messages from the app’s Home tab in Slack.
				</CardDescription>
			</CardHeader>
			<CardContent className="space-y-4">
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load the list of excluded senders"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" && state.refreshFailure !== undefined && (
					<QueryErrorAlert title="This list may be out of date" {...state.refreshFailure} />
				)}
				{state.status === "ready" && optOuts.length === 0 && (
					<p className="text-sm text-muted-foreground">No one is on this list.</p>
				)}
				{(state.status === "loading" || (state.status === "ready" && optOuts.length > 0)) && (
					<Table aria-label="Excluded Slack senders" aria-busy={state.status === "loading"}>
						<TableHeader>
							<TableRow>
								<TableHead>Person</TableHead>
								<TableHead>Excluded since</TableHead>
							</TableRow>
						</TableHeader>
						{state.status === "loading" ? (
							<TableSkeleton columns={["w-24", "w-20"]} rows={2} />
						) : (
							<TableBody>
								{optOuts.map((optOut) => (
									<TableRow key={optOut.slackUserId}>
										<TableCell className="wrap-anywhere whitespace-normal">
											{optOut.name ?? `Slack user ${optOut.slackUserId}`}
										</TableCell>
										<TableCell>{formatDate(optOut.optedOutAt)}</TableCell>
									</TableRow>
								))}
							</TableBody>
						)}
					</Table>
				)}
			</CardContent>
		</Card>
	);
}
