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

/** The people whose Slack messages Hephaestus does not read, because they opted out. */
export function SlackOptOutsCard({ optOuts, state }: SlackOptOutsCardProps) {
	return (
		<Card>
			<CardHeader>
				<CardTitle render={<h2>People who opted out</h2>} />
				<CardDescription>
					Hephaestus does not read the messages of these people in any channel. Each person can opt
					in again from the app’s Home tab in Slack.
				</CardDescription>
			</CardHeader>
			<CardContent className="space-y-4">
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load who opted out"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" && state.refreshFailure !== undefined && (
					<QueryErrorAlert title="This list may be out of date" {...state.refreshFailure} />
				)}
				{state.status === "ready" && optOuts.length === 0 && (
					<p className="text-sm text-muted-foreground">Nobody opted out.</p>
				)}
				{(state.status === "loading" || (state.status === "ready" && optOuts.length > 0)) && (
					<Table aria-label="People who opted out" aria-busy={state.status === "loading"}>
						<TableHeader>
							<TableRow>
								<TableHead>Person</TableHead>
								<TableHead>Opted out</TableHead>
							</TableRow>
						</TableHeader>
						{state.status === "loading" ? (
							<TableSkeleton columns={["w-32", "w-20"]} rows={2} />
						) : (
							<TableBody>
								{optOuts.map((optOut) => (
									<TableRow key={optOut.slackUserId}>
										<TableCell>{optOut.name ?? `Slack user ${optOut.slackUserId}`}</TableCell>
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
