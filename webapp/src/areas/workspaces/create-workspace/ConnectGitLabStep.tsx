import { CircleCheckIcon, OctagonXIcon } from "lucide-react";
import type { SubmitEvent } from "react";

import type { GitLabTokenValidationRequest } from "@/api/types.gen";
import { InlineLink } from "@/components/common/InlineLink";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	PasswordInput,
	PasswordInputControl,
	PasswordInputToggle,
} from "@/components/ui/password-input";
import { firstNonBlank } from "@/lib/text";

import { useWizard } from "./wizard-context";

export interface ConnectGitLabStepProps {
	/** A check of the token is under way. */
	validating?: boolean;
	/** Why the last check of the current token got no answer, in words for the reader. */
	checkFailure?: string;
	/** Checks the token against the instance. The wizard state receives the answer. */
	onValidate: (request: GitLabTokenValidationRequest) => void;
}

export function ConnectGitLabStep({
	validating = false,
	checkFailure,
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
				<FieldLabel>GitLab instance</FieldLabel>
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
						data-agent-secret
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
				{state.tokenValidationResult?.valid === true && (
					<Alert>
						<CircleCheckIcon aria-hidden="true" className="text-success" />
						<AlertTitle>Token valid</AlertTitle>
						<AlertDescription>
							Authenticated as <strong>{state.tokenValidationResult.username}</strong>
						</AlertDescription>
					</Alert>
				)}
			</AlertRegion>

			{state.tokenValidationResult && !state.tokenValidationResult.valid && (
				<Alert variant="destructive">
					<OctagonXIcon aria-hidden="true" />
					<AlertTitle>Token validation failed</AlertTitle>
					<AlertDescription>
						{firstNonBlank(state.tokenValidationResult.error) ??
							"We could not validate that token. Check it, then try again."}
					</AlertDescription>
				</Alert>
			)}

			{checkFailure !== undefined && (
				<Alert variant="destructive">
					<OctagonXIcon aria-hidden="true" />
					<AlertTitle>We could not check that token</AlertTitle>
					<AlertDescription>{checkFailure}</AlertDescription>
				</Alert>
			)}
		</div>
	);
}
