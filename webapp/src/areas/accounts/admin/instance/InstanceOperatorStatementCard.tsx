import { Landmark } from "lucide-react";
import { type SubmitEvent, useState } from "react";

import type { OperatorStatementSettings, UpdateOperatorStatementRequest } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { Textarea } from "@/components/ui/textarea";
import { hasText } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

export type InstanceOperatorStatementState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			statement: OperatorStatementSettings;
			pending: boolean;
			/** Set when the latest read failed, so `statement` is the last known one. */
			refreshFailure?: RefreshFailure;
	  };

export interface InstanceOperatorStatementCardProps {
	state: InstanceOperatorStatementState;
	/** A blank text is sent as null, which clears it. */
	onSave: (statement: UpdateOperatorStatementRequest) => void;
}

/** Who runs this server, as every signed-in person reads it in their settings. */
export function InstanceOperatorStatementCard({
	state,
	onSave,
}: InstanceOperatorStatementCardProps) {
	return (
		<Card>
			<CardHeader>
				<CardTitle
					className="flex items-center gap-2"
					render={
						<h2>
							<Landmark className="size-4 text-muted-foreground" aria-hidden />
							Who runs this server
						</h2>
					}
				/>
				<CardDescription>
					Tell people who runs this instance and where to get help. Anyone signed in can read this
					in their settings, under Privacy, also without a workspace.
				</CardDescription>
			</CardHeader>
			<CardContent>
				{state.status === "loading" && <Skeleton className="h-64 rounded-lg" />}
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load who runs this server"
						retrySubject="who runs this server"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" && (
					<div className="flex flex-col gap-4">
						{state.refreshFailure !== undefined && (
							<QueryErrorAlert
								title="This statement may be out of date"
								retrySubject="who runs this server"
								{...state.refreshFailure}
							/>
						)}
						{/* The form starts again when the saved statement differs. A new revision alone, from
						    another setting on this row, keeps what the admin typed. */}
						<StatementForm
							key={JSON.stringify([
								state.statement.name,
								state.statement.statementUrl,
								state.statement.notEmployer,
								state.statement.supportResources,
							])}
							statement={state.statement}
							pending={state.pending}
							onSave={onSave}
						/>
					</div>
				)}
			</CardContent>
		</Card>
	);
}

function StatementForm({
	statement,
	pending,
	onSave,
}: {
	statement: OperatorStatementSettings;
	pending: boolean;
	onSave: (statement: UpdateOperatorStatementRequest) => void;
}) {
	const [name, setName] = useState(statement.name ?? "");
	const [statementUrl, setStatementUrl] = useState(statement.statementUrl ?? "");
	const [notEmployer, setNotEmployer] = useState(statement.notEmployer);
	const [supportResources, setSupportResources] = useState(statement.supportResources ?? "");
	const [submitted, setSubmitted] = useState(false);
	const nameMissing = notEmployer && textOrNull(name) === null;

	const submit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		setSubmitted(true);
		if (nameMissing) {
			return;
		}
		onSave({
			name: textOrNull(name),
			statementUrl: textOrNull(statementUrl),
			notEmployer,
			supportResources: textOrNull(supportResources),
		});
	};

	return (
		<form onSubmit={submit} noValidate>
			<FieldGroup>
				<Field invalid={submitted && nameMissing}>
					<FieldLabel>Name</FieldLabel>
					<Input
						value={name}
						maxLength={200}
						autoComplete="organization"
						onChange={(event) => setName(event.target.value)}
					/>
					<FieldDescription>The organization or person who runs this server.</FieldDescription>
					{submitted && nameMissing && (
						<FieldError match>
							Enter a name before you declare that it is not the employer.
						</FieldError>
					)}
				</Field>
				<Field>
					<FieldLabel>Statement address</FieldLabel>
					<Input
						type="url"
						inputMode="url"
						value={statementUrl}
						maxLength={2000}
						placeholder="https://"
						onChange={(event) => setStatementUrl(event.target.value)}
					/>
					<FieldDescription>
						Link to a page that explains how the operator runs this instance. Use HTTP or HTTPS.
					</FieldDescription>
				</Field>
				<Field orientation="horizontal">
					<FieldContent>
						<FieldLabel>Not the employer of the people who use this server</FieldLabel>
						<FieldDescription>
							Turn this on only when it is true. People then read that you say you are not their
							employer.
						</FieldDescription>
					</FieldContent>
					<Switch checked={notEmployer} onCheckedChange={(next) => setNotEmployer(next)} />
				</Field>
				<Field>
					<FieldLabel>Where to find help</FieldLabel>
					<Textarea
						value={supportResources}
						maxLength={4000}
						rows={4}
						onChange={(event) => setSupportResources(event.target.value)}
					/>
					<FieldDescription>
						Use plain text. Web addresses become links. Hephaestus includes this text in replies to
						Slack direct messages about self-harm. Slack guests and non-members can receive it.
					</FieldDescription>
				</Field>
				<div>
					<Button type="submit" pending={pending}>
						Save
					</Button>
				</div>
			</FieldGroup>
		</form>
	);
}

/** A text of only spaces is not set, as the server reads it. */
function textOrNull(text: string): string | null {
	return hasText(text.trim()) ? text : null;
}
