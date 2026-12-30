import { CircleCheckIcon, OctagonXIcon } from "lucide-react";
import type { SubmitEvent } from "react";
import { AccountRef } from "@/integrations/items/AccountRef";

import type { GitLabTokenValidationRequest } from "@/api/types.gen";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import {
	PasswordInput,
	PasswordInputControl,
	PasswordInputToggle,
} from "@/components/ui/password-input";
import { Mark as GitLabMark } from "@/integrations/gitlab/components/Mark";
import { problemDetailOf, problemKindOf, problemStatusOf } from "@/lib/problem-detail";

import { useWizard } from "./wizard-context";

export interface ConnectGitLabStepProps {
	/** A check of the token is under way. */
	validating?: boolean;
	/** Why the last check of the current token did not accept it, as the request threw it. */
	checkError?: unknown;
	/** Checks the token against the instance. The wizard state receives the answer. */
	onValidate: (request: GitLabTokenValidationRequest) => void;
}

export function ConnectGitLabStep({
	validating = false,
	checkError,
	onValidate,
}: ConnectGitLabStepProps) {
	const { state, dispatch } = useWizard();

	const handleSubmit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		if (validating) {
			return;
		}
		const accessToken = state.accessToken.trim();
		// Persist the trimmed token so downstream steps use normalized data
		dispatch({ type: "SET_PAT", value: accessToken });
		onValidate({ accessToken, serverUrl: state.serverUrl });
	};

	return (
		<div className="flex flex-col gap-4">
			<Field>
				<FieldLabel>
					<GitLabMark aria-hidden size={16} className="shrink-0" />
					GitLab instance
				</FieldLabel>
				<Input value={state.serverUrl} disabled />
				<FieldDescription>
					The GitLab instance Hephaestus reads from, set by an instance admin.
				</FieldDescription>
			</Field>

			<form className="flex flex-col gap-4" onSubmit={handleSubmit}>
				<Field>
					<FieldLabel>Access token</FieldLabel>
					<PasswordInput
						value={state.accessToken}
						onValueChange={(value) => dispatch({ type: "SET_PAT", value })}
						autoComplete="off"
						required
					>
						{/* `required` alone takes a token of only spaces. */}
						<PasswordInputControl placeholder="glpat-... or glgat-..." pattern=".*\S.*" />
						<PasswordInputToggle aria-label="Show token" />
					</PasswordInput>
					<FieldDescription>
						Use a{" "}
						<InlineLink
							href={`${state.serverUrl}/help/user/group/settings/group_access_tokens`}
							external
						>
							group access token
						</InlineLink>{" "}
						with the <strong>Owner</strong> role and the <code className="text-xs">api</code> scope.
						Webhook registration needs the Owner role. Turn on token rotation for long-lived setups.
					</FieldDescription>
					<FieldError>Enter an access token</FieldError>
				</Field>

				{/* Not turned off for an empty field: a press says what is missing and moves focus there. */}
				<Button pending={validating} type="submit">
					Validate token
				</Button>
			</form>

			<AlertRegion>
				{state.tokenValidationResult && (
					<Alert>
						<CircleCheckIcon aria-hidden="true" className="text-success" />
						<AlertTitle>Token valid</AlertTitle>
						<AlertDescription>
							Authenticated as{" "}
							<AccountRef
								provider="GITLAB"
								name={state.tokenValidationResult.username}
								className="font-semibold"
							/>
						</AlertDescription>
					</Alert>
				)}
			</AlertRegion>

			{checkError !== undefined && (
				<Alert variant="destructive">
					<OctagonXIcon aria-hidden="true" />
					<AlertTitle>
						{problemKindOf(problemStatusOf(checkError)) === "rejected"
							? "Token not accepted"
							: "We could not check that token"}
					</AlertTitle>
					<AlertDescription>
						{problemDetailOf(
							checkError,
							"The GitLab instance did not answer. Try again in a moment.",
						)}
					</AlertDescription>
				</Alert>
			)}
		</div>
	);
}
