import { type RefObject, useRef } from "react";
import { isVisibleReference } from "@/lib/item-reference";

import type { IdentityProviderView, IdentityView } from "@/api/types.gen";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/sentence";
import { loginProvider } from "@/integrations/login";
import { SETTINGS } from "@/lib/commands/settings-pages";
import { asDate, formatDate } from "@/lib/dates";
import type { LoadState } from "@/lib/panel-state";
import { hasRegistrationId, isSignInProvider } from "@/lib/sign-in-providers";
import { firstNonBlank, hasText } from "@/lib/text";

import { SettingsGroup, type SettingsGroupProps, SettingsRow } from "./SettingsGroup";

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
 * remaining sign-in identity. The server checks again when the person disconnects an account.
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

	// A missing origin on either side cannot prove a match. Keep that deployment available.
	const linkableProviders = providers.filter((provider) => {
		if (provider.use === "DEV_SIGN_IN") {
			return false;
		}
		const type = provider.providerType?.toUpperCase();
		if (!hasText(type)) {
			return true;
		}
		if (loginProvider(type).perInstance) {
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

	// A provider without a stated use is no way to connect anything, so it is not offered.
	const offeredProviders = linkableProviders.filter(
		(provider) =>
			provider.use === "SIGN_IN" ||
			(provider.use === "LINK_ONLY" && hasRegistrationId(provider.registrationId)),
	);

	// The server protects the last sign-in identity even if its registration is no longer listed.
	const signInCount = identities.filter((identity) => identity.use === "SIGN_IN").length;
	const canConnectSignIn = offeredProviders.some(isSignInProvider);

	const references = identities.map(({ reference }) => reference);
	return (
		<LinkedAccountsFrame headingRef={headingRef} list>
			<ItemScope items={references}>
				{identities.map((identity) => {
					const { reference } = identity;
					const linkedAt = asDate(identity.linkedAt);
					const lastLogin = asDate(identity.lastLoginAt);
					const isOnlySignIn = identity.use === "SIGN_IN" && signInCount === 1;
					const name = isVisibleReference(reference)
						? refText(reference, "named", undefined, references)
						: "unavailable account";
					return (
						<SettingsRow
							key={identity.id}
							ref={focusHeading}
							role="listitem"
							label={
								isVisibleReference(reference) ? (
									<ItemReference to={reference} level="placed" />
								) : (
									"Account unavailable"
								)
							}
							description={
								<>
									{linkedAt && <p>Connected {formatDate(linkedAt)}</p>}
									{lastLogin && <p>Last sign-in {formatDate(lastLogin)}</p>}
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
									name={name}
									use={identity.use}
									unlink={{
										pending: unlinkingId === identity.id,
										onConfirm: () => onUnlink(identity.id),
									}}
								/>
							)}
						</SettingsRow>
					);
				})}
			</ItemScope>
			{offeredProviders.map((provider) => {
				const { mark: Icon, name, rationale } = loginProvider(provider.providerType);
				const label =
					firstNonBlank(
						provider.displayName,
						provider.use === "LINK_ONLY" ? undefined : provider.registrationId,
					) ?? name;
				const { registrationId } = provider;
				return (
					<SettingsRow
						key={registrationId ?? label}
						role="listitem"
						media={Icon && <Icon aria-hidden />}
						label={label}
						description={provider.use === "LINK_ONLY" ? rationale : undefined}
					>
						<Button
							variant="outline"
							size="sm"
							disabled={!hasRegistrationId(registrationId)}
							onClick={() => {
								if (hasRegistrationId(registrationId)) {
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
	use: IdentityView["use"];
	unlink: { pending: boolean; onConfirm: () => void };
}

function UnlinkControl({ headingRef, name, use, unlink }: UnlinkControlProps) {
	const trigger = useRef<HTMLButtonElement>(null);

	let description: string | undefined;
	if (use === "LINK_ONLY") {
		description =
			"Hephaestus will stop attributing work from this account to you. You can connect it again at any time.";
	} else if (use === "SIGN_IN") {
		description =
			"You’ll no longer be able to sign in to Hephaestus with this account. You can connect it again at any time.";
	}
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
				description={description}
				confirmLabel="Disconnect"
				confirmVariant="destructive"
				finalFocus={() => trigger.current ?? headingRef.current}
				onConfirm={unlink.onConfirm}
			/>
		</AlertDialog>
	);
}
