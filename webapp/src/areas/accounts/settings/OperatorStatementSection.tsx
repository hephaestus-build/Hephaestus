import type { OperatorStatement } from "@/api/types.gen";
import { PlainTextWithLinks } from "@/components/patterns/content/PlainTextWithLinks";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { SETTINGS } from "@/lib/commands/settings-pages";

import { SettingSkeleton, SettingsGroup, SettingsRow } from "./SettingsGroup";

export type OperatorStatementState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| { status: "ready"; statement: OperatorStatement };

export interface OperatorStatementSectionProps {
	state: OperatorStatementState;
}

/**
 * Who runs this server, and where a person finds human help. That the operator is not the employer is
 * the operator's own declaration, so the row says that they say it. Nothing here says what an employer
 * can see: an admin of a workspace can work for the same employer.
 */
export function OperatorStatementSection({ state }: OperatorStatementSectionProps) {
	return (
		<SettingsGroup
			id="operator"
			title={SETTINGS.operator.label}
			aria-busy={state.status === "loading"}
			notice={
				state.status === "error" && (
					<QueryErrorAlert title="We could not load who runs this server" {...state} />
				)
			}
		>
			{state.status === "loading" && <SettingSkeleton />}
			{state.status === "ready" && <Statement statement={state.statement} />}
		</SettingsGroup>
	);
}

function Statement({ statement }: { statement: OperatorStatement }) {
	const { name, statementUrl, notEmployer, supportResources } = statement;
	return (
		<>
			<SettingsRow
				label="Who runs it"
				description={
					name === undefined ? (
						"No operator details are available for this server."
					) : (
						<>
							{name}.{notEmployer && " They say that they are not your employer."}
						</>
					)
				}
			>
				{name !== undefined && statementUrl !== undefined && (
					<InlineLink href={statementUrl} external>
						Read their statement
					</InlineLink>
				)}
			</SettingsRow>
			<SettingsRow
				label="Where to find help"
				description={
					supportResources === undefined ? (
						"No support resources are set for this server."
					) : (
						<PlainTextWithLinks text={supportResources} />
					)
				}
			/>
		</>
	);
}
