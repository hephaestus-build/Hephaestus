import { useId, useState } from "react";

import { Skeleton } from "@/components/ui/skeleton";
import { asDate, formatCalendarDate } from "@/lib/dates";

import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader } from "@/components/ui/card";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { problemDetailOf } from "@/lib/problem-detail";

import { WorkspaceIntegrationCardHeading } from "./WorkspaceIntegrationCardHeading";

/** Takes focus when GitLab is disconnected: the card where it connects again, or what the page shows until the data is erased. */
export const SCM_TOKEN_HEADING_ID = "scm-token-heading";

interface WorkspaceScmTokenSettingsProps {
	providerLabel: string;
	reconnect?: boolean;
	pending: boolean;
	error: unknown;
	tokenExpiresAt?: Date | string | null;
	tokenExpiryCheckedAt?: Date | null;
	isLoadingTokenMetadata?: boolean;
	tokenMetadataError?: unknown;
	onSave: (token: string) => Promise<boolean>;
}

export function WorkspaceScmTokenSettings({
	providerLabel,
	reconnect = false,
	pending,
	error,
	onSave,
	tokenExpiresAt,
	tokenExpiryCheckedAt,
	isLoadingTokenMetadata = false,
	tokenMetadataError,
}: WorkspaceScmTokenSettingsProps) {
	const id = useId();
	let buttonLabel = pending ? "Replacing token…" : "Replace token";
	if (reconnect) {
		buttonLabel = pending ? "Reconnecting…" : `Reconnect ${providerLabel}`;
	}
	const isGitLab = providerLabel === "GitLab";
	// GitLab also takes a group or project access token, so only GitHub’s is always a personal one.
	const tokenName = isGitLab ? "access token" : "personal access token";
	const expiresAt = asDate(tokenExpiresAt);
	// Only GitLab records a checked expiry, so a missing date proves "no expiry" for GitLab alone.
	let expiryDescription = isGitLab
		? "The token expiry is not available yet."
		: `The token expiry is not available for this connection. Check the token in ${providerLabel} and replace it below if it has expired or been revoked.`;
	if (isGitLab && tokenExpiryCheckedAt && tokenExpiresAt == null) {
		expiryDescription = "The token has no expiry.";
	}
	if (expiresAt) {
		expiryDescription = `The token expires on ${formatCalendarDate(expiresAt)}.`;
	}
	if (tokenMetadataError != null) {
		expiryDescription = "We could not load the token expiry.";
	}

	const [token, setToken] = useState("");
	const handleSave = async () => {
		if (!token.trim() || pending) {
			return;
		}
		if (await onSave(token.trim())) {
			setToken("");
		}
	};

	return (
		<Card>
			<CardHeader>
				<WorkspaceIntegrationCardHeading id={SCM_TOKEN_HEADING_ID} tabIndex={-1}>
					{isGitLab ? "Access token" : "Personal access token"}
				</WorkspaceIntegrationCardHeading>
				<CardDescription>
					{reconnect
						? `Reconnect this workspace to the same ${providerLabel} group with a new token. Hephaestus syncs the work again. If you used selected projects, select them again after reconnecting.`
						: `Replace the token used for this workspace’s ${providerLabel} connection. Existing repositories and synced work are kept.`}
				</CardDescription>
			</CardHeader>
			<CardContent className="space-y-4">
				{!reconnect &&
					(isLoadingTokenMetadata ? (
						<Skeleton className="h-4 w-52" />
					) : (
						<p className="text-sm text-muted-foreground">{expiryDescription}</p>
					))}
				<form
					className="space-y-4"
					onSubmit={(event) => {
						event.preventDefault();
						void handleSave();
					}}
				>
					<Field invalid={error != null}>
						<FieldLabel>New {tokenName}</FieldLabel>
						<Input
							id={id}
							type="password"
							autoComplete="new-password"
							value={token}
							onChange={(event) => setToken(event.target.value)}
							disabled={pending}
							required
						/>
						<FieldDescription>
							Use a token of the same {providerLabel} account that can reach the same repositories
							and has the permissions that your integration needs. With another account, Hephaestus
							may be unable to change or remove comments that it already posted. Hephaestus never
							shows the current token.
						</FieldDescription>
						{error != null && (
							<FieldError match>
								{problemDetailOf(
									error,
									reconnect
										? "We could not reconnect GitLab. Try again."
										: "We could not replace the token. Try again.",
								)}
							</FieldError>
						)}
					</Field>
					<Button pending={pending} type="submit" disabled={!token.trim() || pending}>
						{buttonLabel}
					</Button>
				</form>
			</CardContent>
		</Card>
	);
}
