import { Link } from "@tanstack/react-router";
import { MailIcon, SendIcon } from "lucide-react";
import { type SubmitEvent, useState } from "react";
import { definitionFor } from "@/components/patterns/status/status-def";

import type { EmailStatus, EmailTestResponse } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { AlertRegion } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { settingsLink } from "@/domain/navigation/settings-pages";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { EMAIL_TEST_OUTCOME_DEFS } from "./email-test-outcome-defs";
import { LAST_EMAIL_RESULT_DEFS } from "./last-email-result-defs";

export type InstanceEmailState = PanelState<{ email: EmailStatus }>;

export interface InstanceEmailCardProps {
	/** Whether email is set up, and what became of the last one. */
	state: InstanceEmailState;
	pending: boolean;
	result?: EmailTestResponse;
	onSendTest: (to: string | undefined) => void;
}

function LastEmailStatus({ configured, lastEmail, waitingForRetry }: EmailStatus) {
	const def = lastEmail && definitionFor(LAST_EMAIL_RESULT_DEFS, lastEmail.result);
	return (
		<div className="flex flex-col gap-1 text-sm">
			{!configured && (
				<p>
					This instance does not send email. The mail server host or the sender address is not set.
				</p>
			)}
			<div className="flex flex-wrap items-center gap-2">
				<span className="font-medium">Last email</span>
				{lastEmail && def ? (
					<>
						<StatusBadge def={def} />
						<RelativeTime value={lastEmail.at} />
					</>
				) : (
					<span className="text-muted-foreground">None on record</span>
				)}
			</div>
			{lastEmail && def && lastEmail.result !== "SENT" && (
				<p className="text-muted-foreground">{def.description}</p>
			)}
			{waitingForRetry > 0 && (
				<p className="text-muted-foreground">
					{waitingForRetry === 1
						? "1 email waits for another try."
						: `${waitingForRetry} emails wait for another try.`}
				</p>
			)}
		</div>
	);
}

export function InstanceEmailCard({ state, pending, result, onSendTest }: InstanceEmailCardProps) {
	const [to, setTo] = useState("");

	const submit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		if (pending) {
			return;
		}
		const trimmed = to.trim();
		onSendTest(trimmed === "" ? undefined : trimmed);
	};

	const def = result ? definitionFor(EMAIL_TEST_OUTCOME_DEFS, result.outcome) : undefined;

	return (
		<Card>
			<CardHeader>
				<CardTitle
					className="flex items-center gap-2"
					render={
						<h2>
							<MailIcon className="size-4 text-muted-foreground" aria-hidden />
							Email
						</h2>
					}
				/>
				<CardDescription>
					Hephaestus sends account emails through the mail server configured with{" "}
					<code>SPRING_MAIL_HOST</code>. A test email uses the same transport as account
					notifications, including the restore hold. A successful test confirms the mail server
					accepted the email, not inbox delivery.
				</CardDescription>
			</CardHeader>
			<form onSubmit={submit} className="flex flex-col gap-4">
				<CardContent className="space-y-4">
					{state.status === "loading" && <Skeleton className="h-10 rounded-lg" />}
					{state.status === "error" && (
						<QueryErrorAlert
							error={state.error}
							title="We could not load the last email"
							pending={state.pending}
							onRetry={state.onRetry}
						/>
					)}
					{state.status === "ready" && <LastEmailStatus {...state.email} />}
					<FieldGroup>
						<Field orientation="responsive">
							<FieldContent>
								<FieldLabel>Recipient</FieldLabel>
								<FieldDescription>
									Leave empty to send to the verified address on your own account.
								</FieldDescription>
							</FieldContent>
							<Input
								className="w-full @md/field-group:w-56"
								type="email"
								value={to}
								onChange={(event) => setTo(event.target.value)}
								placeholder="Your verified address"
								autoComplete="off"
								readOnly={pending}
							/>
						</Field>
					</FieldGroup>
					{/* In the page before the first result, so a screen reader announces each one. */}
					<AlertRegion>
						{result && def ? (
							<div className="flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
								<StatusBadge def={def} />
								<span className="min-w-0 wrap-anywhere">
									{result.outcome === "SENT" && hasText(result.to) ? (
										<>
											to <span className="font-medium text-foreground">{result.to}</span>
											{hasText(result.messageId) ? (
												<>
													{" "}
													· message ID <code className="text-xs">{result.messageId}</code>
												</>
											) : null}
										</>
									) : (
										def.description
									)}
								</span>
							</div>
						) : null}
					</AlertRegion>
					{result?.outcome === "SENT" && (
						<p className="text-sm text-muted-foreground">
							Choose your optional email notifications in{" "}
							<InlineLink
								render={<Link {...settingsLink("notifications", "email")} />}
								tone="prose"
							>
								your settings
							</InlineLink>
							.
						</p>
					)}
				</CardContent>
				<CardFooter>
					<Button pending={pending} type="submit" variant="outline">
						<SendIcon aria-hidden />
						{pending ? "Sending…" : "Send test email"}
					</Button>
				</CardFooter>
			</form>
		</Card>
	);
}
