import { LinkIcon, Unlink } from "lucide-react";
import { type ReactNode, type RefObject, useRef } from "react";
import { Section } from "@/components/patterns/page/Section";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import type { LoadState } from "@/lib/panel-state";

import type { IdentityProviderView, IdentityView } from "@/api/types.gen";
import { getProviderIcon } from "@/components/icons/integration-provider-icons";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { asDate, formatDate } from "@/lib/dates";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { firstNonBlank, hasText } from "@/lib/text";

import { LINK_ONLY_PROVIDER_TYPES } from "@/lib/sign-in-providers";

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

type LinkableProvider = IdentityProviderView & { registrationId: string };

/**
 * Why each link-only account is worth connecting. These accounts are linked, never signed in with, so the copy
 * has to earn the click on its own — the account it links to is not a way into Hephaestus.
 */
const LINK_ONLY_RATIONALE: Record<string, string> = {
	SLACK: "Message Hephaestus directly and choose whether it can use your channel messages.",
	OUTLINE: "Let Hephaestus recognize the documents you write in Outline.",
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
			<LinkedAccountsFrame headingRef={headingRef}>
				<ItemGroup variant="outline" aria-busy="true" aria-label="Loading connected accounts…">
					{Array.from({ length: 2 }, (_, index) => (
						<Item key={index} variant="row" role="listitem">
							<ItemMedia variant="icon">
								<Skeleton className="size-4" />
							</ItemMedia>
							<ItemContent>
								<Skeleton className="h-4 w-32" />
								<Skeleton className="h-4 w-44" />
							</ItemContent>
							<ItemActions>
								<Skeleton className="h-8 w-28" />
							</ItemActions>
						</Item>
					))}
				</ItemGroup>
			</LinkedAccountsFrame>
		);
	}
	if (state.status === "error") {
		return (
			<LinkedAccountsFrame headingRef={headingRef}>
				<QueryErrorAlert title="We could not load your connected accounts" {...state} />
			</LinkedAccountsFrame>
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

	// Slack and Outline link an identity but are never a way in, so they cannot be offered among the
	// sign-in providers — they get their own explained CTA instead. An instance can run SEVERAL of
	// a type (Outline is unique on (type, base_url), one row per deployment), so this is a list and
	// never a single `find(...)` match; each unconnected one is named by its display name.
	const linkOnlyProviders = linkableProviders.filter(
		(provider): provider is LinkableProvider =>
			LINK_ONLY_PROVIDER_TYPES.has(provider.providerType?.toUpperCase() ?? "") &&
			Boolean(provider.registrationId),
	);
	const signInProviders = linkableProviders.filter(
		(provider) => !LINK_ONLY_PROVIDER_TYPES.has(provider.providerType?.toUpperCase() ?? ""),
	);

	const signInCount = identities.filter(signsIn).length;
	// A sign-in provider offered below would let the last one go; Slack and Outline would not.
	const canConnectSignIn = signInProviders.some(
		(provider) =>
			SIGN_IN_PROVIDER_TYPES.has(provider.providerType?.toUpperCase() ?? "") &&
			hasText(provider.registrationId),
	);

	return (
		<LinkedAccountsFrame headingRef={headingRef}>
			{identities.length === 0 ? (
				<EmptyState
					icon={<LinkIcon aria-hidden="true" />}
					title="No connected accounts yet"
					description="Connect a provider below to sign in with it or attribute your work to this account."
				/>
			) : (
				<ItemGroup variant="outline">
					{identities.map((identity) => {
						const Icon = getProviderIcon(identity.providerType);
						// An OIDC subject is an opaque key, never a name: the server names the identity by its provider.
						const figma = identity.providerType === "FIGMA";
						const linkedAt = asDate(identity.linkedAt);
						const name = figma
							? "Figma account"
							: (firstNonBlank(
									identity.displayName,
									identity.username,
									identity.providerType.toUpperCase() === "OIDC" ? undefined : identity.subject,
								) ?? getProviderLabel(identity.providerType, "Account"));
						const lastLogin = asDate(identity.lastLoginAt);

						return (
							<Item ref={focusHeading} key={identity.id} variant="row" role="listitem">
								<ItemMedia variant="icon">
									<Icon />
								</ItemMedia>
								<ItemContent>
									<ItemTitle>
										<span className="truncate">{name}</span>
										{hasText(identity.providerType) && (
											<Badge variant="secondary">
												{getProviderLabel(identity.providerType, "Another provider")}
											</Badge>
										)}
									</ItemTitle>
									{figma && linkedAt && (
										<ItemDescription>Connected {formatDate(linkedAt)}</ItemDescription>
									)}
									{!figma && lastLogin && (
										<ItemDescription>Last sign-in {formatDate(lastLogin)}</ItemDescription>
									)}
								</ItemContent>
								<ItemActions>
									<UnlinkControl
										headingRef={headingRef}
										identityId={identity.id}
										name={name}
										providerType={identity.providerType}
										isOnlySignIn={signsIn(identity) && signInCount <= 1}
										canConnectSignIn={canConnectSignIn}
										unlink={{
											pending: unlinkingId === identity.id,
											onConfirm: () => onUnlink(identity.id),
										}}
									/>
								</ItemActions>
							</Item>
						);
					})}
				</ItemGroup>
			)}

			{linkOnlyProviders.length > 0 && (
				<ItemGroup variant="outline">
					{linkOnlyProviders.map((provider) => {
						const type = provider.providerType?.toUpperCase() ?? "";
						const Icon = getProviderIcon(type);
						const label =
							firstNonBlank(provider.displayName) ?? getProviderLabel(type, "this account");
						const { registrationId } = provider;
						return (
							<Item key={registrationId} variant="row" role="listitem">
								<ItemMedia variant="icon">
									<Icon />
								</ItemMedia>
								<ItemContent>
									<ItemTitle>{label}</ItemTitle>
									<ItemDescription>{LINK_ONLY_RATIONALE[type]}</ItemDescription>
								</ItemContent>
								<ItemActions>
									<Button
										variant="outline"
										size="sm"
										onClick={() => onLink(registrationId)}
										aria-label={`Connect ${label}`}
									>
										Connect
									</Button>
								</ItemActions>
							</Item>
						);
					})}
				</ItemGroup>
			)}

			{signInProviders.length > 0 && (
				<div className="space-y-2 pt-2">
					<h3 className="text-sm font-medium">Connect another account</h3>
					<p className="text-xs text-muted-foreground">
						Sign in to the service to link it to your Hephaestus account.
					</p>
					<div className="flex flex-wrap gap-2 pt-1">
						{signInProviders.map((provider) => {
							const Icon = getProviderIcon(provider.providerType);
							const label =
								firstNonBlank(provider.displayName, provider.registrationId) ?? "provider";
							return (
								<Button
									key={provider.registrationId ?? label}
									variant="outline"
									size="sm"
									onClick={() => {
										if (hasText(provider.registrationId)) {
											onLink(provider.registrationId);
										}
									}}
									disabled={!hasText(provider.registrationId)}
									aria-label={`Connect ${label}`}
								>
									<Icon data-icon="inline-start" aria-hidden />
									Connect {label}
								</Button>
							);
						})}
					</div>
				</div>
			)}

			{linkableProviders.length === 0 && identities.length > 0 && (
				<p className="pt-2 text-xs text-muted-foreground">
					You’ve connected all available providers.
				</p>
			)}
		</LinkedAccountsFrame>
	);
}

function LinkedAccountsFrame({
	headingRef,
	children,
}: {
	headingRef: RefObject<HTMLHeadingElement | null>;
	children: ReactNode;
}) {
	return (
		<Section
			title="Connected accounts"
			headingRef={headingRef}
			size="lg"
			description="Connect an account so Hephaestus can recognize your work. Some accounts also let you sign in."
		>
			{children}
		</Section>
	);
}

interface UnlinkControlProps {
	headingRef: RefObject<HTMLHeadingElement | null>;
	identityId: number;
	name: string;
	providerType?: string;
	/** The account's one remaining sign-in identity, which the server refuses to disconnect. */
	isOnlySignIn: boolean;
	/** Another sign-in account is offered below, which would let this one go. */
	canConnectSignIn: boolean;
	unlink: { pending: boolean; onConfirm: () => void };
}

/**
 * The account's only sign-in identity cannot be disconnected, since that would lock the account out,
 * so it gets a sentence saying why in place of the control; a disabled button's reason would be
 * unreachable by keyboard. A link-only account beside it stays free to disconnect.
 */
function UnlinkControl({
	headingRef,
	identityId,
	name,
	providerType,
	isOnlySignIn,
	canConnectSignIn,
	unlink,
}: UnlinkControlProps) {
	const trigger = useRef<HTMLButtonElement>(null);
	if (isOnlySignIn) {
		return (
			<p
				id={`lockout-hint-${identityId}`}
				className="max-w-3xs shrink-0 text-xs text-muted-foreground"
			>
				{canConnectSignIn
					? "This is your only sign-in method. Connect another one before you disconnect this account."
					: "This is your only sign-in method. You cannot disconnect it."}
			</p>
		);
	}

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
						variant="quiet"
						size="sm"
						aria-busy={unlink.pending}
						aria-disabled={unlink.pending}
						aria-label={unlink.pending ? `Disconnecting… ${name}` : `Disconnect ${name}`}
						data-agent-hidden
						className="shrink-0 hover:text-destructive"
					>
						<Unlink className="mr-1.5 size-3.5" aria-hidden="true" />
						{unlink.pending ? "Disconnecting…" : "Disconnect"}
					</Button>
				}
			/>
			<ConfirmDialogContent
				title={`Disconnect ${name}?`}
				description={
					isLinkOnly
						? `Hephaestus will stop attributing your ${provider} activity to this account. You can reconnect ${provider} at any time from User settings.`
						: `You’ll no longer be able to sign in to Hephaestus with this ${provider} account. You can connect it again in User settings.`
				}
				confirmLabel="Disconnect"
				confirmVariant="destructive"
				finalFocus={() => trigger.current ?? headingRef.current}
				onConfirm={unlink.onConfirm}
			/>
		</AlertDialog>
	);
}
