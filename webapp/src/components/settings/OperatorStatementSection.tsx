import type { OperatorStatement } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { InlineLink } from "@/components/common/InlineLink";
import { PlainTextWithLinks } from "@/components/common/PlainTextWithLinks";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";

export type OperatorStatementState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| { status: "ready"; statement: OperatorStatement };

export interface OperatorStatementSectionProps {
	state: OperatorStatementState;
}

/**
 * Who runs this server, in the operator's words, and where a person finds human help. The promise
 * about the employer shows only when the operator has declared that it is not the employer: never
 * while the statement loads or cannot be read.
 */
export function OperatorStatementSection({ state }: OperatorStatementSectionProps) {
	return (
		<section className="space-y-4" aria-labelledby="operator-statement-heading">
			<h2 id="operator-statement-heading" className="text-xl font-semibold">
				Who runs this server
			</h2>
			{state.status === "loading" && (
				<div
					className="space-y-2"
					role="status"
					aria-busy="true"
					aria-label="Loading who runs this server…"
				>
					<Skeleton className="h-4 w-64 max-w-full" />
					<Skeleton className="h-4 w-80 max-w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load who runs this server"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && <Statement statement={state.statement} />}
		</section>
	);
}

function Statement({ statement }: { statement: OperatorStatement }) {
	return (
		<div className="space-y-4 text-sm">
			{statement.name === undefined ? (
				<p className="text-muted-foreground">
					The people who run this server have not said who they are.
				</p>
			) : (
				<div className="space-y-1">
					<p>
						<span className="font-medium">{statement.name}</span> runs this server.
					</p>
					{statement.statementUrl !== undefined && (
						<p>
							<InlineLink href={statement.statementUrl} external>
								Read their statement
							</InlineLink>
						</p>
					)}
				</div>
			)}
			{statement.notEmployer && statement.name !== undefined && (
				<p>{statement.name} is not your employer. Your employer sees nothing about you.</p>
			)}
			<div className="space-y-1">
				<h3 className="font-medium">Where to find help</h3>
				{statement.supportResources === undefined ? (
					<p className="text-muted-foreground">No support resources are set for this server.</p>
				) : (
					<PlainTextWithLinks text={statement.supportResources} />
				)}
			</div>
		</div>
	);
}
