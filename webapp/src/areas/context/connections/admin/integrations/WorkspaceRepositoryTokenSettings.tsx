import { type ReactNode, useRef, useState } from "react";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { connectionScope, scmSettings } from "@/areas/context/connections/lib/settings";
import { Section } from "@/components/patterns/page/Section";
import { ItemReference } from "@/domain/items/ItemReference";
import { isAvailableReference, isVisibleReference } from "@/domain/navigation/reference-visibility";
import { capitalise } from "@/lib/text";

import { Skeleton } from "@/components/ui/skeleton";
import { asDate, formatCalendarDate } from "@/lib/dates";

import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import {
	PasswordInput,
	PasswordInputControl,
	PasswordInputToggle,
} from "@/components/ui/password-input";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { problemDetailOf } from "@/lib/problem-detail";

/** The section where a code tool connects again, or what the level shows until the data is erased. */
export const SCM_CONNECTION_ID = "scm-connection";
/** Takes focus when the tool is disconnected. */
export const SCM_CONNECTION_HEADING_ID = `${SCM_CONNECTION_ID}-title`;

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
	/** A problem of the connection asks for a new token, so the form stands open. */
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
	// The form leaves when the replacement is stored, and focus goes to the button that opens it
	// again. A reconnect mounts a new section, and its heading takes the focus.
	const toggle = useRef<HTMLButtonElement>(null);
	const heading = useRef<HTMLHeadingElement>(null);
	const afterForm = () => toggle.current ?? document.getElementById(SCM_CONNECTION_HEADING_ID);
	const inputLeaves = useFocusOnLeave(afterForm);
	const submitLeaves = useFocusOnLeave(afterForm);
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

	let description: ReactNode = purpose;
	if (reconnect) {
		description = (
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
		);
	} else if (isLoadingTokenMetadata && !open) {
		description = <Skeleton className="h-4 w-52" />;
	}

	return (
		<Section
			id={SCM_CONNECTION_ID}
			level={3}
			headingRef={heading}
			title={capitalise(tokenName)}
			description={description}
			actions={
				required ? undefined : (
					// One button, so that focus stays on it while the form opens and closes.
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
				)
			}
		>
			{open && (
				<div className="max-w-2xl space-y-4">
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
								<PasswordInputControl ref={inputLeaves} />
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
							ref={submitLeaves}
							pending={pending}
							type="submit"
							disabled={!token.trim() || pending}
							// A form that stands open stays until the connection is read again, and the stored
							// token empties its field. The button keeps the focus, so it does not fall to the drawer.
							focusableWhenDisabled
						>
							{buttonLabel}
						</Button>
					</form>
				</div>
			)}
		</Section>
	);
}
