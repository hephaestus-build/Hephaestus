import { type RefObject, useRef } from "react";

import type { IdentityProviderView, IdentityView } from "@/api/types.gen";
import { getProviderIcon } from "@/components/icons/integration-provider-icons";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { SETTINGS } from "@/lib/commands/settings-pages";
import { asDate, formatDate } from "@/lib/dates";
import type { LoadState } from "@/lib/panel-state";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { LINK_ONLY_PROVIDER_TYPES } from "@/lib/sign-in-providers";
import { firstNonBlank, hasText } from "@/lib/text";

import { SettingsGroup, type SettingsGroupProps, SettingsRow } from "./SettingsGroup";

/**
 * The identities the server counts as a way in when it refuses to disconnect the last one. Named
 * rather than derived from the link-only set: the server counts no other type, so an identity of a
 * type not listed here never holds the account's last sign-in.
 */
const SIGN_IN_PROVIDER_TYPES = new Set(["GITHUB", "GITLAB", "OIDC", "FIGMA"]);

const signsIn = (identity: IdentityView) =>
	SIGN_IN_PROVIDER_TYPES.has(identity.providerType.toUpperCase());

/**
 * Providers an instance can run more than one deployment of, each its own registration. An account
 * linked to one deployment is not linked to another, so these are matched by origin, not by type. An
 * OIDC provider is matched by its issuer, path included, which the server sends on both sides.
 */
const PER_INSTANCE_PROVIDER_TYPES = new Set(["GITLAB", "OUTLINE", "OIDC"]);

/**
 * Why each link-only account is worth connecting. These accounts are linked, never signed in with, so the copy
 * has to earn the click on its own — the account it links to is not a way into Hephaestus.
 */
const LINK_ONLY_RATIONALE: Record<string, string> = {
	SLACK: "Ask Hephaestus questions in Slack.",
	OUTLINE: "Match the documents you write to you.",
};

export interface LinkedAccountsSectionProps {
	identities: IdentityView[];
	providers: IdentityProviderView[];
	/**
	 * The deployments the signed-in account is linked to, as the current user reports them: each
	 * provider type with the canonical origin its identity came from, or an OIDC provider's issuer.
	 */
	linkedProviders: readonly { type: string; serverUrl?: string }[];
	/**
	 * Start the link flow for a provider. Re-runs sign-in with that provider and
	 * attaches the resulting identity to the current account (top-level redirect).
	 */
	onLink: (registrationId: string) => void;
	onUnlink: (identityId: number) => void;
	/** Id of the identity currently being disconnected — shows a spinner and blocks repeat clicks. */
	unlinkingId?: number | null;
	state: LoadState;
}

/**
 * Settings section for federated identities (ADR 0017 native auth).
 *
 * Users can connect additional providers (re-running sign-in, which links the resulting
 * identity to this account) and disconnect ones they no longer want — except the last
 * remaining identity, which is kept so the account can never be locked out of sign-in.
 */
export function LinkedAccountsSection({
	identities,
	providers,
	linkedProviders,
	onLink,
	onUnlink,
	unlinkingId = null,
	state,
}: LinkedAccountsSectionProps) {
	// A disconnect unmounts the row and its trigger, and focus would otherwise drop to <body>.
	const headingRef = useRef<HTMLHeadingElement>(null);
	const focusHeading = useFocusOnLeave(headingRef);

	if (state.status === "loading") {
		return (
			<LinkedAccountsFrame headingRef={headingRef} list="Loading connected accounts…" aria-busy>
				{Array.from({ length: 2 }, (_, index) => (
					<SettingsRow
						key={index}
						role="listitem"
						media={<Skeleton className="size-4" />}
						label={<Skeleton className="h-4 w-32" />}
						description={<Skeleton className="h-4 w-44" />}
					>
						<Skeleton className="h-8 w-28" />
					</SettingsRow>
				))}
			</LinkedAccountsFrame>
		);
	}
	if (state.status === "error") {
		return (
			<LinkedAccountsFrame
				headingRef={headingRef}
				notice={<QueryErrorAlert title="We could not load your connected accounts" {...state} />}
			/>
		);
	}

	const linkedProviderTypes = new Set(
		identities.map((identity) => identity.providerType.toUpperCase()),
	);

	// Providers the account can still link. A GitLab or Outline deployment is linked only when the
	// account reports that type at that same origin; an origin missing on either side proves nothing,
	// so the deployment stays offered. Every other type allows one deployment, so a linked identity of
	// that type is enough. The synthetic DEV sign-in is not a federated identity — it is never offered
	// as something to "connect".
	const linkableProviders = providers.filter((provider) => {
		const type = provider.providerType?.toUpperCase();
		if (type === "DEV") {
			return false;
		}
		if (!hasText(type)) {
			return true;
		}
		if (PER_INSTANCE_PROVIDER_TYPES.has(type)) {
			// An origin, or an OIDC provider's exact issuer, on both sides.
			const instance = provider.baseUrl;
			return !(
				hasText(instance) &&
				linkedProviders.some(
					(linked) => linked.type.toUpperCase() === type && linked.serverUrl === instance,
				)
			);
		}
		return !linkedProviderTypes.has(type);
	});

	const signInCount = identities.filter(signsIn).length;
	// A sign-in provider that is not connected yet would let the last one go; Slack and Outline would not.
	const canConnectSignIn = linkableProviders.some(
		(provider) =>
			SIGN_IN_PROVIDER_TYPES.has(provider.providerType?.toUpperCase() ?? "") &&
			hasText(provider.registrationId),
	);

	return (
		<LinkedAccountsFrame headingRef={headingRef} list>
			{identities.map((identity) => {
				const Icon = getProviderIcon(identity.providerType);
				const providerLabel = getProviderLabel(identity.providerType, "Another provider");
				// An OIDC subject is an opaque key, never a name: the server names the identity by its provider.
				const figma = identity.providerType === "FIGMA";
				const ownName = figma
					? undefined
					: firstNonBlank(
							identity.displayName,
							identity.username,
							identity.providerType.toUpperCase() === "OIDC" ? undefined : identity.subject,
						);
				const linkedAt = asDate(identity.linkedAt);
				const lastLogin = asDate(identity.lastLoginAt);
				const isOnlySignIn = signsIn(identity) && signInCount <= 1;
				const details = [
					ownName,
					figma && linkedAt && `Connected ${formatDate(linkedAt)}`,
					!figma && lastLogin && `Last sign-in ${formatDate(lastLogin)}`,
				].filter(Boolean);

				return (
					<SettingsRow
						key={identity.id}
						ref={focusHeading}
						role="listitem"
						media={<Icon />}
						label={providerLabel}
						description={
							<>
								{details.length > 0 && <p>{details.join(" · ")}</p>}
								{isOnlySignIn && (
									// The server refuses to disconnect it. A disabled button's reason would be out of
									// reach of the keyboard, so a sentence stands in for the control.
									<p>
										{canConnectSignIn
											? "This is your only way to sign in. Connect another one to disconnect it."
											: "This is your only way to sign in, so it stays connected."}
									</p>
								)}
							</>
						}
					>
						{!isOnlySignIn && (
							<UnlinkControl
								headingRef={headingRef}
								name={ownName ?? providerLabel}
								providerType={identity.providerType}
								unlink={{
									pending: unlinkingId === identity.id,
									onConfirm: () => onUnlink(identity.id),
								}}
							/>
						)}
					</SettingsRow>
				);
			})}
			{linkableProviders.map((provider) => {
				const type = provider.providerType?.toUpperCase() ?? "";
				const Icon = getProviderIcon(type);
				const label =
					firstNonBlank(
						provider.displayName,
						LINK_ONLY_PROVIDER_TYPES.has(type) ? undefined : provider.registrationId,
					) ?? getProviderLabel(type, "Another provider");
				const { registrationId } = provider;
				return (
					<SettingsRow
						key={registrationId ?? label}
						role="listitem"
						media={<Icon />}
						label={label}
						description={LINK_ONLY_RATIONALE[type]}
					>
						<Button
							variant="outline"
							size="sm"
							disabled={!hasText(registrationId)}
							onClick={() => {
								if (hasText(registrationId)) {
									onLink(registrationId);
								}
							}}
							aria-label={`Connect ${label}`}
						>
							Connect
						</Button>
					</SettingsRow>
				);
			})}
		</LinkedAccountsFrame>
	);
}

function LinkedAccountsFrame({
	headingRef,
	...group
}: Pick<SettingsGroupProps, "list" | "aria-busy" | "notice" | "children"> & {
	headingRef: RefObject<HTMLHeadingElement | null>;
}) {
	return (
		<SettingsGroup
			id="connected-accounts"
			title={SETTINGS["connected-accounts"].label}
			headingRef={headingRef}
			description="Hephaestus recognizes your work by these accounts."
			{...group}
		/>
	);
}

interface UnlinkControlProps {
	headingRef: RefObject<HTMLHeadingElement | null>;
	name: string;
	providerType?: string;
	unlink: { pending: boolean; onConfirm: () => void };
}

function UnlinkControl({ headingRef, name, providerType, unlink }: UnlinkControlProps) {
	const trigger = useRef<HTMLButtonElement>(null);

	const provider = getProviderLabel(providerType);
	// Slack and Outline are link-only — they are never a sign-in method, so the consequence copy must
	// not claim the user is losing one.
	const isLinkOnly = LINK_ONLY_PROVIDER_TYPES.has(providerType?.toUpperCase() ?? "");
	return (
		<AlertDialog>
			<AlertDialogTrigger
				render={
					<Button
						ref={trigger}
						pending={unlink.pending}
						variant="outline"
						size="sm"
						aria-busy={unlink.pending}
						aria-disabled={unlink.pending}
						aria-label={unlink.pending ? `Disconnecting… ${name}` : `Disconnect ${name}`}
						data-agent-hidden
					>
						{unlink.pending ? "Disconnecting…" : "Disconnect"}
					</Button>
				}
			/>
			<ConfirmDialogContent
				title={`Disconnect ${name}?`}
				description={
					isLinkOnly
						? `Hephaestus will stop attributing your ${provider} activity to this account. You can reconnect ${provider} at any time.`
						: `You’ll no longer be able to sign in to Hephaestus with this ${provider} account. You can connect it again at any time.`
				}
				confirmLabel="Disconnect"
				confirmVariant="destructive"
				finalFocus={() => trigger.current ?? headingRef.current}
				onConfirm={unlink.onConfirm}
			/>
		</AlertDialog>
	);
}
