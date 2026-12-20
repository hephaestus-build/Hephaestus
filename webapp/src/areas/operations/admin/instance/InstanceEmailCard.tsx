import { Link } from "@tanstack/react-router";
import { MailIcon, SendIcon } from "lucide-react";
import { type SubmitEvent, useState } from "react";
import { definitionFor } from "@/components/common/status-def";

import type { EmailTestResponse } from "@/api/types.gen";
import { InlineLink } from "@/components/common/InlineLink";
import { StatusBadge } from "@/components/common/StatusBadge";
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
import { Input } from "@/components/ui/input";
import { hasText } from "@/lib/text";

import { EMAIL_TEST_OUTCOME_DEFS } from "./email-test-outcome-defs";

export interface InstanceEmailCardProps {
	pending: boolean;
	result?: EmailTestResponse;
	onSendTest: (to: string | undefined) => void;
}

export function InstanceEmailCard({ pending, result, onSendTest }: InstanceEmailCardProps) {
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
				<CardTitle className="flex items-center gap-2">
					<MailIcon className="size-4 text-muted-foreground" aria-hidden />
					Email
				</CardTitle>
				<CardDescription>
					Hephaestus sends account emails through the mail server configured with{" "}
					<code>SPRING_MAIL_HOST</code>. A test email uses the same transport as account
					notifications, including silent mode. A successful test confirms the mail server accepted
					the email, not inbox delivery.
				</CardDescription>
			</CardHeader>
			<form onSubmit={submit} className="flex flex-col gap-4">
				<CardContent className="space-y-4">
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
								disabled={pending}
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
							<InlineLink render={<Link to="/settings" />} className="underline">
								User settings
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
