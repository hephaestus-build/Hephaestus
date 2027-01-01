import { OctagonXIcon } from "lucide-react";
import type { SubmitEvent } from "react";

import type { GitLabTokenValidationRequest } from "@/api/types.gen";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import {
	PasswordInput,
	PasswordInputControl,
	PasswordInputToggle,
} from "@/components/ui/password-input";
import { problemDetailOf, problemKindOf, problemStatusOf } from "@/lib/problem-detail";

import { useWizard } from "./wizard-context";

export interface ConnectGitLabStepProps {
	/** A check of the token is under way. */
	checking?: boolean;
	/** GitLab accepted the token, and the first page of its groups is on its way. */
	loadingGroups?: boolean;
	/** Why the last check of the current token did not accept it, as the request threw it. */
	checkError?: unknown;
	/** Why the groups of an accepted token did not load, as the request threw it. */
	groupsError?: unknown;
	/** Checks the token against the instance. The route then reads its groups and opens the next step. */
	onCheck: (request: GitLabTokenValidationRequest) => void;
}

/** The token of a new GitLab connection. Its one button goes on when GitLab accepts the token. */
export function ConnectGitLabStep({
	checking = false,
	loadingGroups = false,
	checkError,
	groupsError,
	onCheck,
}: ConnectGitLabStepProps) {
	const { state, dispatch } = useWizard();
	const pending = checking || loadingGroups;
	let next = "Next";
	if (checking) {
		next = "Checking token…";
	} else if (loadingGroups) {
		next = "Loading groups…";
	}

	const handleSubmit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		if (pending) {
			return;
		}
		const accessToken = state.accessToken.trim();
		// Persist the trimmed token so downstream steps use normalized data
		dispatch({ type: "SET_PAT", value: accessToken });
		onCheck({ accessToken, serverUrl: state.serverUrl });
	};

	return (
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

			{checkError !== undefined && (
				<Alert variant="destructive">
					<OctagonXIcon aria-hidden="true" />
					<AlertTitle>
						{problemKindOf(problemStatusOf(checkError)) === "rejected"
							? "Token not accepted"
							: "Couldn’t check that token"}
					</AlertTitle>
					<AlertDescription>
						{problemDetailOf(
							checkError,
							"The GitLab instance did not answer. Try again in a moment.",
						)}
					</AlertDescription>
				</Alert>
			)}
			{groupsError !== undefined && (
				<Alert variant="destructive">
					<OctagonXIcon aria-hidden="true" />
					<AlertTitle>Couldn’t load your groups</AlertTitle>
					<AlertDescription>
						{problemDetailOf(groupsError, "Try again in a moment.")}
					</AlertDescription>
				</Alert>
			)}

			{/* Not turned off for an empty field: a press says what is missing and moves focus there. */}
			<Button className="self-end" type="submit" pending={pending}>
				{next}
			</Button>
		</form>
	);
}
