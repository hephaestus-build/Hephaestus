import { type ReactNode, type SubmitEvent, useId, useState } from "react";

import type { PasskeyStatus } from "@/api/types.gen";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import {
	Dialog,
	DialogClose,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
	DialogTrigger,
} from "@/components/ui/dialog";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { SETTINGS } from "@/domain/navigation/settings-pages";
import { copyToClipboard } from "@/lib/clipboard";
import type { PanelState } from "@/lib/panel-state";

import {
	SettingSkeleton,
	SettingsEmpty,
	SettingsGroup,
	type SettingsGroupProps,
	SettingsRow,
	SettingSwitch,
} from "@/modules/platform/navigation/shared/SettingsGroup";

export type PasskeyAction = "register" | "verify" | "protection" | "remove" | "codes" | "recover";

export interface PasskeySectionProps {
	state: PanelState<{ passkeys: PasskeyStatus }>;
	operationError?: string;
	pendingAction?: PasskeyAction;
	pendingCredentialId?: string;
	recoveryCodes?: string[];
	supported: boolean;
	level?: SettingsGroupProps["level"];
	onRegister: (label: string) => void;
	onVerify: () => void;
	onProtection: (enabled: boolean) => void;
	onRemove: (id: string) => void;
	onCreateRecoveryCodes: () => void;
	onRecover: (code: string) => void;
}

interface Confirmation {
	title: string;
	description: string;
	/** Names the action, so the button says what pressing it does. */
	confirmLabel: string;
	action: () => void;
}

const PASSKEY_REMOVAL = {
	description:
		"This passkey will stop working. Other sessions will end. Verify a remaining passkey to restore protected access.",
	confirmLabel: "Remove passkey",
};

// The server keeps the recovery codes only while a passkey remains, and admin access that requires a
// passkey stays locked until a new one is added and verified.
const LAST_PASSKEY_REMOVAL = {
	description:
		"This is your last passkey. Removing it also deletes your recovery codes and signs you out of your other sessions. Admin access that requires a passkey stays locked until you add and verify a new one.",
	confirmLabel: "Remove last passkey",
};

/**
 * How removing a listed passkey is confirmed, and the id of the reason it stays, if it does. The last
 * passkey stays while recovery or personal protection still depends on it.
 */
function passkeyRemoval(
	{ credentials, recoveryRequired, protectionEnabled, assuranceEnforced }: PasskeyStatus,
	id: string,
): { copy: typeof PASSKEY_REMOVAL; heldBy?: string } {
	const removalCopy = assuranceEnforced
		? PASSKEY_REMOVAL
		: {
				...PASSKEY_REMOVAL,
				description: "This passkey will stop working. Your other sessions will end.",
			};
	const lastRemovalCopy = assuranceEnforced
		? LAST_PASSKEY_REMOVAL
		: {
				...LAST_PASSKEY_REMOVAL,
				description:
					"This is your last passkey. Removing it also deletes your recovery codes and signs you out of your other sessions.",
			};
	if (credentials.length !== 1) {
		return { copy: removalCopy };
	}
	if (recoveryRequired) {
		return { copy: lastRemovalCopy, heldBy: `${id}-recovery-active` };
	}
	if (protectionEnabled) {
		return { copy: lastRemovalCopy, heldBy: `${id}-last` };
	}
	return { copy: lastRemovalCopy };
}

/** The instance policy, scoped as it applies: instance administration and workspace administration differ. */
function passkeyRequirement({
	assuranceEnforced,
	instanceAdminRequired,
	workspaceAdminRequired,
}: PasskeyStatus): string | undefined {
	if (!assuranceEnforced) {
		return undefined;
	}
	if (instanceAdminRequired && workspaceAdminRequired) {
		return "This instance requires one for instance and workspace administration.";
	}
	if (instanceAdminRequired) {
		return "This instance requires one for instance administration.";
	}
	if (workspaceAdminRequired) {
		return "This instance requires one for workspace administration.";
	}
	return undefined;
}

/** Keep each policy's visible consequences together, including its confirmation dialogs. */
function passkeyPolicyCopy(assuranceEnforced: boolean) {
	if (assuranceEnforced) {
		return {
			recovery:
				"Recovery is active. Register and verify a new passkey before you use admin access.",
			protection:
				"Require passkey verification for your admin access. When this is off, any passkey that this instance or a workspace requires is still asked for.",
			recoveryConfirmation:
				"This removes all passkeys and ends your other sessions. Admin access stays blocked until you register and verify a new passkey.",
		};
	}
	return {
		recovery: "Recovery is active.",
		protection: "This server does not ask for passkeys now. Your choice is kept.",
		recoveryConfirmation: "This removes all passkeys and ends your other sessions.",
	};
}

export function PasskeySection({
	state,
	operationError,
	pendingAction,
	pendingCredentialId,
	recoveryCodes,
	supported,
	level,
	onRegister,
	onVerify,
	onProtection,
	onRemove,
	onCreateRecoveryCodes,
	onRecover,
}: PasskeySectionProps) {
	const id = useId();

	const [confirmation, setConfirmation] = useState<Confirmation | null>(null);
	if (state.status !== "ready" && confirmation !== null) {
		setConfirmation(null);
	}
	// The dialog keeps showing its last subject while it closes, so its button keeps that label too.
	const [confirmLabel, setConfirmLabel] = useState("");
	const ask = (next: Confirmation) => {
		setConfirmLabel(next.confirmLabel);
		setConfirmation(next);
	};
	const [recoveryCode, setRecoveryCode] = useState("");
	const pending = pendingAction !== undefined;
	const codes = recoveryCodes && (
		<div className="space-y-2 text-sm">
			<p>
				Save these recovery codes somewhere safe. Hephaestus shows them only now. Each code works
				once.
			</p>
			<ul aria-label="Recovery codes" data-agent-secret data-agent-hidden>
				{recoveryCodes.map((code) => (
					<li key={code}>
						<code className="break-all">{code}</code>
					</li>
				))}
			</ul>
			<Button
				variant="outline"
				size="sm"
				onClick={() => copyToClipboard(recoveryCodes.join("\n"), "Recovery codes copied.")}
			>
				Copy codes
			</Button>
		</div>
	);
	let notice: ReactNode;
	let description: ReactNode;
	let rows: ReactNode;
	let verificationStatus = "";
	let add: ReactNode;
	if (state.status === "loading") {
		rows = <SettingSkeleton />;
	} else if (state.status === "error") {
		notice = (
			<>
				<QueryErrorAlert
					title="We could not load your passkeys"
					retrySubject="passkeys"
					{...state}
				/>
				{codes}
			</>
		);
	} else {
		const { passkeys: status } = state;
		const { credentials } = status;
		const policyCopy = passkeyPolicyCopy(status.assuranceEnforced);
		// The server asks for a recent confirmation before any change to an enrolled account: adding
		// another passkey, removing one, protection and recovery codes. A first passkey needs none.
		const locked = status.assuranceEnforced && credentials.length > 0 && !status.verified;
		const lockedReasonId = locked ? `${id}-locked` : undefined;
		// Every change to the passkeys waits for the one in flight and for a recent confirmation.
		const unavailable = pending || locked;
		const removal = passkeyRemoval(status, id);
		const removalReasons = [lockedReasonId, removal.heldBy].filter(
			(reason) => reason !== undefined,
		);
		if (pendingAction === "protection") {
			verificationStatus = "Saving personal protection…";
		} else if (status.verified) {
			// `verified` is a recent check, fresh enough for sensitive actions, not a session-long grant.
			verificationStatus = "Recently confirmed.";
		}
		const requirement = passkeyRequirement(status);
		description = `A passkey confirms it’s you before administration.${
			requirement === undefined ? "" : ` ${requirement}`
		}`;
		notice = (
			<>
				{status.recoveryRequired && (
					<p id={`${id}-recovery-active`} role="alert" className="text-sm">
						{policyCopy.recovery}
					</p>
				)}
				{!supported && (
					<p role="alert" className="text-sm">
						This browser cannot use passkeys here. Use a current browser on HTTPS.
					</p>
				)}
			</>
		);
		add = (
			<AddPasskeyDialog
				pending={pendingAction === "register"}
				disabled={unavailable || !supported}
				lockedReasonId={lockedReasonId}
				// Once a passkey exists, confirming with it comes first.
				variant={credentials.length > 0 ? "outline" : "default"}
				onRegister={onRegister}
			/>
		);
		rows = (
			<>
				{locked && (
					<SettingsRow
						label="Confirm it’s you"
						description={
							<span id={lockedReasonId}>
								Confirm it’s you with one of your passkeys before you add or remove a passkey,
								change protection or create recovery codes.
							</span>
						}
					>
						<Button
							size="sm"
							pending={pendingAction === "verify"}
							disabled={pending || !supported}
							focusableWhenDisabled
							className="aria-disabled:opacity-50"
							aria-busy={pendingAction === "verify"}
							onClick={onVerify}
						>
							{pendingAction === "verify" ? "Verifying passkey…" : "Verify passkey"}
						</Button>
					</SettingsRow>
				)}
				{credentials.length === 0 ? (
					<SettingsEmpty>
						{status.assuranceEnforced
							? "No passkeys yet. Add one to protect admin access."
							: "No passkeys yet. This server does not ask for one now."}
					</SettingsEmpty>
				) : (
					<div>
						<div role="list" className="-my-3 divide-y *:py-3">
							{credentials.map((credential) => (
								<SettingsRow
									key={credential.id}
									role="listitem"
									label={credential.label}
									description={
										removal.heldBy === `${id}-last` && (
											<span id={removal.heldBy}>
												Turn off personal admin protection before you remove your last passkey.
											</span>
										)
									}
								>
									<Button
										variant="outline"
										size="sm"
										aria-label={`Remove ${credential.label}`}
										data-agent-hidden
										disabled={unavailable || removal.heldBy !== undefined}
										focusableWhenDisabled
										className="aria-disabled:opacity-50"
										aria-describedby={
											removalReasons.length > 0 ? removalReasons.join(" ") : undefined
										}
										onClick={() =>
											ask({
												title: `Remove ${credential.label}?`,
												...removal.copy,
												action: () => onRemove(credential.id),
											})
										}
									>
										{pendingAction === "remove" && pendingCredentialId === credential.id
											? "Removing passkey…"
											: "Remove"}
									</Button>
								</SettingsRow>
							))}
						</div>
					</div>
				)}
				{credentials.length > 0 && (
					<>
						<div className="space-y-3">
							<SettingsRow
								label="Recovery codes"
								description="They replace your passkeys if you lose every device."
							>
								<Button
									variant="outline"
									size="sm"
									disabled={unavailable}
									focusableWhenDisabled
									className="aria-disabled:opacity-50"
									aria-describedby={lockedReasonId}
									aria-label={pendingAction === "codes" ? undefined : "Create new recovery codes"}
									data-agent-hidden
									onClick={() =>
										ask({
											title: "Create new recovery codes?",
											description:
												"Any recovery codes you saved before stop working. Save the new codes at once, because Hephaestus shows them only then.",
											confirmLabel: "Create codes",
											action: onCreateRecoveryCodes,
										})
									}
								>
									{pendingAction === "codes" ? "Creating recovery codes…" : "Create new"}
								</Button>
							</SettingsRow>
							{codes}
						</div>
						<SettingSwitch
							label="Personal admin protection"
							description={policyCopy.protection}
							checked={status.protectionEnabled}
							onChange={onProtection}
							disabled={unavailable}
							aria-describedby={lockedReasonId}
							data-agent-confirm="Turns passkey verification for your admin access on or off."
						/>
					</>
				)}
				<Collapsible>
					<SettingsRow
						label="Recover passkeys"
						description="For when you lost every device. This removes your passkeys and signs out your other sessions. It does not grant admin access."
					>
						<CollapsibleTrigger
							render={<Button variant="outline" size="sm" aria-label="Recover passkeys" />}
						>
							Recover
						</CollapsibleTrigger>
					</SettingsRow>
					<CollapsibleContent>
						<div className="space-y-2 pt-3 pb-1 text-sm">
							<Label htmlFor={`${id}-recovery`}>Recovery code</Label>
							<Input
								id={`${id}-recovery`}
								type="password"
								data-agent-secret
								value={recoveryCode}
								autoComplete="off"
								onChange={(event) => setRecoveryCode(event.target.value)}
							/>
							<Button
								variant="outline"
								disabled={pending || recoveryCode.trim().length === 0}
								data-agent-hidden
								onClick={() => {
									ask({
										title: "Start passkey recovery?",
										description: policyCopy.recoveryConfirmation,
										confirmLabel: "Start recovery",
										action: () => {
											onRecover(recoveryCode.trim());
											setRecoveryCode("");
										},
									});
								}}
							>
								{pendingAction === "recover" ? "Starting recovery…" : "Start recovery"}
							</Button>
						</div>
					</CollapsibleContent>
				</Collapsible>
			</>
		);
	}
	return (
		<>
			<SettingsGroup
				id="passkeys"
				title={SETTINGS.passkeys.label}
				level={level}
				aria-busy={state.status === "loading" || pending}
				description={description}
				notice={notice}
				actions={
					<div className="flex flex-wrap items-center gap-3">
						<p role="status" className="text-sm text-muted-foreground">
							{verificationStatus}
						</p>
						{add}
					</div>
				}
			>
				{rows}
				{operationError !== undefined && (
					<p role="alert" className="text-sm text-destructive">
						{operationError}
					</p>
				)}
			</SettingsGroup>
			<ConfirmDialog
				subject={confirmation}
				title={(subject) => subject.title}
				description={(subject) => subject.description}
				confirmLabel={confirmLabel}
				onConfirm={(subject) => subject.action()}
				onClose={() => setConfirmation(null)}
			/>
		</>
	);
}

/** Asks for the name before the browser asks for the device. */
function AddPasskeyDialog({
	pending,
	disabled,
	lockedReasonId,
	variant,
	onRegister,
}: {
	pending: boolean;
	disabled: boolean;
	lockedReasonId: string | undefined;
	variant: "default" | "outline";
	onRegister: PasskeySectionProps["onRegister"];
}) {
	const [open, setOpen] = useState(false);
	const submit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		const name = new FormData(event.currentTarget).get("name");
		setOpen(false);
		onRegister(typeof name === "string" ? name.trim() : "");
	};
	return (
		<Dialog open={open} onOpenChange={setOpen}>
			<DialogTrigger
				render={
					<Button
						size="sm"
						variant={variant}
						pending={pending}
						disabled={disabled}
						focusableWhenDisabled
						className="aria-disabled:opacity-50"
						aria-describedby={lockedReasonId}
						data-agent-hidden
					/>
				}
			>
				{pending ? "Adding passkey…" : "Add passkey"}
			</DialogTrigger>
			<DialogContent>
				<form onSubmit={submit} className="grid gap-4">
					<DialogHeader>
						<DialogTitle>Add a passkey</DialogTitle>
						<DialogDescription>
							This turns on personal admin protection and signs you out of your other sessions.
						</DialogDescription>
					</DialogHeader>
					<Field>
						<FieldLabel>Passkey name</FieldLabel>
						<Input name="name" maxLength={100} placeholder="Personal device" autoComplete="off" />
						<FieldDescription>
							Optional. Without a name, the passkey shows the date you added it.
						</FieldDescription>
					</Field>
					<DialogFooter>
						<DialogClose render={<Button variant="outline" />}>Cancel</DialogClose>
						<Button type="submit" data-agent-hidden>
							Add passkey
						</Button>
					</DialogFooter>
				</form>
			</DialogContent>
		</Dialog>
	);
}
