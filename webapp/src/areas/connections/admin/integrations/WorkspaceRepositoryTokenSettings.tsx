import { useRef, useState } from "react";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { connectionScope, scmSettings } from "@/areas/connections/lib/settings";
import { ItemReference } from "@/integrations/items/ItemReference";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";
import { capitalise } from "@/lib/text";

import { Skeleton } from "@/components/ui/skeleton";
import { asDate, formatCalendarDate } from "@/lib/dates";

import { Button } from "@/components/ui/button";
import {
	Card,
	CardAction,
	CardContent,
	CardDescription,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import {
	PasswordInput,
	PasswordInputControl,
	PasswordInputToggle,
} from "@/components/ui/password-input";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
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
	/** The tool refuses the token or Hephaestus cannot read it, so the form stands open. */
	mustReplace?: boolean;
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
	mustReplace = false,
}: WorkspaceRepositoryTokenSettingsProps) {
	const [token, setToken] = useState("");
	// A healthy token is one row. Its form opens on request and closes with the replacement.
	// A write that runs or failed at mount shows its form.
	const [asked, setAsked] = useState(pending || error != null);
	// The form leaves when the replacement is stored, and focus goes back to the button that opened it.
	const toggle = useRef<HTMLButtonElement>(null);
	const inputLeaves = useFocusOnLeave(toggle);
	const submitLeaves = useFocusOnLeave(toggle);
	const settings = scmSettings(entry?.kind);
	if (!entry || !settings) {
		return null;
	}
	const providerLabel = entry.displayName;
	const scope = connectionScope(entry);
	const reconnect = entry.nextAction === "RECONNECT";
	const required = reconnect || mustReplace;
	const account = isVisibleReference(entry.reference) ? entry.reference.place : undefined;
	const { tokenName, checksExpiry } = settings;
	let buttonLabel = pending ? "Replacing token…" : "Replace token";
	if (reconnect) {
		buttonLabel = pending ? "Reconnecting…" : `Reconnect ${providerLabel}`;
	}
	const expiresAt = asDate(tokenExpiresAt);
	// Only GitLab records a checked expiry, so a missing date proves "no expiry" for GitLab alone.
	let expiryDescription = checksExpiry
		? "Token expiration date not yet available."
		: `Hephaestus can’t show this token’s expiration date. Check the token on ${providerLabel} and replace it if it has expired or been revoked.`;
	if (checksExpiry && tokenExpiryCheckedAt && tokenExpiresAt == null) {
		expiryDescription = "This token doesn’t expire.";
	}
	if (expiresAt) {
		expiryDescription = `The token expires on ${formatCalendarDate(expiresAt)}.`;
	}
	if (tokenMetadataError != null) {
		expiryDescription = "Couldn’t load the token’s expiration date.";
	}

	const handleSave = async () => {
		if (!token.trim() || pending) {
			return;
		}
		if (await onSave(token.trim())) {
			setToken("");
			setAsked(false);
		}
	};
	const open = required || asked;
	let purpose = `Replacing the token keeps your existing ${scope.many} and synced work.`;
	if (!open) {
		purpose = expiryDescription;
	}

	return (
		<Card>
			<CardHeader>
				<CardTitle
					id={SCM_CONNECTION_HEADING_ID}
					tabIndex={-1}
					render={<h2>{capitalise(tokenName)}</h2>}
				/>
				{!required && (
					<CardAction>
						{/* One button, so that focus stays on it while the form opens and closes. */}
						<Button
							ref={toggle}
							variant="outline"
							size="sm"
							disabled={pending}
							onClick={() => {
								setToken("");
								setAsked(!open);
							}}
						>
							{open ? "Cancel" : "Replace token"}
						</Button>
					</CardAction>
				)}
				{reconnect && (
					<CardDescription>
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
					</CardDescription>
				)}
				{!reconnect &&
					(isLoadingTokenMetadata && !open ? (
						<Skeleton className="h-4 w-52" />
					) : (
						<CardDescription>{purpose}</CardDescription>
					))}
			</CardHeader>
			{open && (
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
							<PasswordInput
								autoComplete="off"
								value={token}
								onValueChange={setToken}
								disabled={pending}
								required
							>
								<PasswordInputControl ref={required ? undefined : inputLeaves} />
								<PasswordInputToggle aria-label="Show token" />
							</PasswordInput>
							<FieldDescription>
								Use a token from the same {providerLabel} account if possible. It needs access to
								the same {scope.many} and the permissions required by this integration. If you
								change accounts, Hephaestus may be unable to edit or delete its earlier comments.
								Hephaestus never shows the current token.
							</FieldDescription>
							{error != null && (
								<FieldError match>
									{problemDetailOf(
										error,
										reconnect
											? `Couldn’t reconnect ${providerLabel}. Try again.`
											: "Couldn’t replace the token. Try again.",
									)}
								</FieldError>
							)}
						</Field>
						<Button
							ref={required ? undefined : submitLeaves}
							pending={pending}
							type="submit"
							disabled={!token.trim() || pending}
						>
							{buttonLabel}
						</Button>
					</form>
				</CardContent>
			)}
		</Card>
	);
}
