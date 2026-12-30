import { useState } from "react";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { connectionScope, scmSettings } from "@/areas/connections/lib/settings";
import { ItemReference } from "@/integrations/items/ItemReference";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";
import { capitalise } from "@/lib/text";

import { Skeleton } from "@/components/ui/skeleton";
import { asDate, formatCalendarDate } from "@/lib/dates";

import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import {
	PasswordInput,
	PasswordInputControl,
	PasswordInputToggle,
} from "@/components/ui/password-input";
import { problemDetailOf } from "@/lib/problem-detail";

/** Takes focus when the tool is disconnected: the card where it connects again, or what the page shows until the data is erased. */
export const SCM_CONNECTION_HEADING_ID = "scm-connection-heading";

interface WorkspaceRepositoryTokenSettingsProps {
	entry:
		| Pick<IntegrationCatalogEntry, "kind" | "scope" | "reference" | "nextAction" | "displayName">
		| undefined;
	pending: boolean;
	error: unknown;
	tokenExpiresAt?: Date | string | null;
	tokenExpiryCheckedAt?: Date | null;
	isLoadingTokenMetadata?: boolean;
	tokenMetadataError?: unknown;
	onSave: (token: string) => Promise<boolean>;
}

export function WorkspaceRepositoryTokenSettings({
	entry,
	pending,
	error,
	onSave,
	tokenExpiresAt,
	tokenExpiryCheckedAt,
	isLoadingTokenMetadata = false,
	tokenMetadataError,
}: WorkspaceRepositoryTokenSettingsProps) {
	const [token, setToken] = useState("");
	const settings = scmSettings(entry?.kind);
	if (!entry || !settings) {
		return null;
	}
	const providerLabel = entry.displayName;
	const scope = connectionScope(entry);
	const reconnect = entry.nextAction === "RECONNECT";
	const account = isVisibleReference(entry.reference) ? entry.reference.place : undefined;
	const { tokenName, checksExpiry } = settings;
	let buttonLabel = pending ? "Replacing token…" : "Replace token";
	if (reconnect) {
		buttonLabel = pending ? "Reconnecting…" : `Reconnect ${providerLabel}`;
	}
	const expiresAt = asDate(tokenExpiresAt);
	// Only GitLab records a checked expiry, so a missing date proves "no expiry" for GitLab alone.
	let expiryDescription = checksExpiry
		? "The token expiry is not available yet."
		: `The token expiry is not available for this connection. Check the token in ${providerLabel} and replace it below if it has expired or been revoked.`;
	if (checksExpiry && tokenExpiryCheckedAt && tokenExpiresAt == null) {
		expiryDescription = "The token has no expiry.";
	}
	if (expiresAt) {
		expiryDescription = `The token expires on ${formatCalendarDate(expiresAt)}.`;
	}
	if (tokenMetadataError != null) {
		expiryDescription = "We could not load the token expiry.";
	}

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
				<CardTitle
					id={SCM_CONNECTION_HEADING_ID}
					tabIndex={-1}
					render={<h2>{capitalise(tokenName)}</h2>}
				/>
				<CardDescription>
					{reconnect ? (
						<>
							Reconnect this workspace to{" "}
							{isAvailableReference(account) ? (
								<>
									the {providerLabel} {settings.accountName}{" "}
									<ItemReference to={account} level="short" interactive={false} />
								</>
							) : (
								providerLabel
							)}{" "}
							with a new token. {settings.afterReconnect}
						</>
					) : (
						`Replace the token used for this workspace’s ${providerLabel} connection. Existing ${scope.many} and synced work are kept.`
					)}
				</CardDescription>
			</CardHeader>
			<CardContent className="space-y-4">
				{reconnect && <ItemReference to={entry.reference} level="placed" interactive={false} />}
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
						<PasswordInput
							autoComplete="off"
							value={token}
							onValueChange={setToken}
							disabled={pending}
							required
						>
							<PasswordInputControl />
							<PasswordInputToggle aria-label="Show token" />
						</PasswordInput>
						<FieldDescription>
							Use a token of the same {providerLabel} account that can reach the same {scope.many}
							and has the permissions that your integration needs. With another account, Hephaestus
							may not be able to change or remove comments that it already posted. Hephaestus never
							shows the current token.
						</FieldDescription>
						{error != null && (
							<FieldError match>
								{problemDetailOf(
									error,
									reconnect
										? `We could not reconnect ${providerLabel}. Try again.`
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
