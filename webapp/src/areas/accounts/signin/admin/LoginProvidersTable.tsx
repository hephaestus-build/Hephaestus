import { KeyRound, Plus } from "lucide-react";
import type { ComponentType } from "react";
import type { LoadState } from "@/lib/panel-state";

import type { LoginProviderView } from "@/api/types.gen";
import {
	type DependentAccounts,
	DependentAccountsNotice,
	type ProviderRemoval,
} from "@/areas/accounts/signin/admin/DependentAccountsNotice";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { EditDeleteActions } from "@/components/patterns/forms/EditDeleteActions";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { CopyButton } from "@/components/ui/copy-button";
import { InputGroup, InputGroupAddon, InputGroupInput } from "@/components/ui/input-group";
import { Switch } from "@/components/ui/switch";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { loginProvider } from "@/domain/accounts/login";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

/** The open confirmation. It names its provider by id, so it reads the row of the current list. */
export interface ProviderConfirm {
	registrationId: string;
	removal: ProviderRemoval;
}

interface LoginProvidersTableProps {
	SourceLabel: ComponentType<{ source: ReturnType<typeof loginProvider> }>;
	providers: LoginProviderView[];
	state: LoadState;
	pending: { changes: ReadonlySet<string>; toggles: ReadonlySet<string> };
	onEdit: (provider: LoginProviderView) => void;
	/** The confirmation belongs to the page, which counts the accounts that it warns about. */
	confirming: ProviderConfirm | null;
	onConfirmingChange: (confirming: ProviderConfirm | null) => void;
	/** The accounts that sign in only with the provider of the open confirmation. */
	dependentAccounts: DependentAccounts;
	onToggleEnabled: (provider: LoginProviderView, enabled: boolean) => void;
	onDelete: (provider: LoginProviderView) => void;
	/** Opens the create dialog — offered from the empty state so it is not a dead end. */
	onAdd?: () => void;
	/**
	 * The id of the heading that takes focus when a row leaves while its Delete has focus, as after a
	 * confirmation dismissed while the delete ran.
	 */
	removedFocusId: string;
}

const SKELETON_COLUMNS = ["w-40", "w-20", "w-60", "w-9", null];

function deploymentSignIn(provider: LoginProviderView) {
	return provider.seededFromEnv === true && provider.use === "SIGN_IN";
}

/** Copy the redirect URI when you register a provider. Before disabling or deleting it, check how many accounts would lose their only sign-in method. */
export function LoginProvidersTable({
	SourceLabel,
	providers,
	state,
	pending,
	onEdit,
	confirming,
	onConfirmingChange,
	dependentAccounts,
	onToggleEnabled,
	onDelete,
	onAdd,
	removedFocusId,
}: LoginProvidersTableProps) {
	// One dialog of each kind for the whole table, driven by the row it targets, not one per row.
	const target = providers.find(
		(provider) =>
			provider.registrationId === confirming?.registrationId && !deploymentSignIn(provider),
	);
	const deleting = confirming?.removal === "delete" ? target : undefined;
	const disabling = confirming?.removal === "disable" ? target : undefined;
	const keepFocusOnPage = useFocusOnLeave(removedFocusId);

	// If the server omits the use, still check which accounts would lose access.
	const showAccounts = target !== undefined && target.use !== "LINK_ONLY";
	const accountsPending = showAccounts && dependentAccounts.status === "loading";
	const isDeletePending = deleting !== undefined && pending.changes.has(deleting.registrationId);

	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load sign-in providers"
				{...state}
				retryRef={keepFocusOnPage}
			/>
		);
	}
	const loading = state.status === "loading";
	if (!loading && providers.length === 0) {
		return (
			<EmptyState
				icon={<KeyRound aria-hidden />}
				title="No sign-in providers yet"
				description="Add a provider so people can sign in or connect an account."
				action={
					onAdd && (
						<Button onClick={onAdd}>
							<Plus className="size-4" aria-hidden />
							Add provider
						</Button>
					)
				}
			/>
		);
	}

	return (
		<>
			<Table stacked aria-label="Sign-in providers" aria-busy={loading || undefined}>
				<TableHeader>
					<TableRow>
						<TableHead scope="col">Provider</TableHead>
						<TableHead scope="col">Type</TableHead>
						<TableHead scope="col">Redirect URI</TableHead>
						<TableHead scope="col">Enabled</TableHead>
						<TableHead scope="col" className="text-end">
							Actions
						</TableHead>
					</TableRow>
				</TableHeader>
				{loading ? (
					<TableSkeleton columns={SKELETON_COLUMNS} rows={3} />
				) : (
					<TableBody>
						{providers.map((provider) => {
							const toggling = pending.toggles.has(provider.registrationId);
							const enabled = provider.enabled === true ? "Yes" : "No";
							const busy = toggling || pending.changes.has(provider.registrationId);
							return (
								<TableRow key={provider.registrationId}>
									<TableHead
										scope="row"
										variant="body"
										className="max-w-64 min-w-40 align-middle font-normal wrap-anywhere"
									>
										<div className="font-medium">{provider.displayName}</div>
										<div className="text-xs text-muted-foreground">{provider.registrationId}</div>
										<div className="text-xs text-muted-foreground">{provider.baseUrl}</div>
									</TableHead>
									<TableCell label="Type">
										<SourceLabel source={loginProvider(provider.type)} />
										{provider.use === "LINK_ONLY" && (
											<div className="mt-1 text-xs text-muted-foreground">Connect only</div>
										)}
									</TableCell>
									<TableCell label="Redirect URI">
										<InputGroup className="max-w-96 @2xl/table:min-w-52">
											<InputGroupInput
												readOnly
												value={provider.redirectUri}
												aria-label={`Redirect URI for ${provider.displayName}`}
												onFocus={(event) => event.currentTarget.select()}
											/>
											<InputGroupAddon align="inline-end">
												<CopyButton
													aria-label={`Copy redirect URI for ${provider.displayName}`}
													value={provider.redirectUri}
												/>
											</InputGroupAddon>
										</InputGroup>
									</TableCell>
									<TableCell label="Enabled">
										{deploymentSignIn(provider) ? (
											enabled
										) : (
											<div className="flex items-center gap-2">
												<Switch
													checked={provider.enabled}
													pending={toggling}
													disabled={pending.changes.has(provider.registrationId)}

													aria-label={provider.displayName}
													data-agent-confirm={
														provider.use === "SIGN_IN"
															? `Turns sign-in with ${provider.displayName} on or off for everyone.`
															: `Turns new account connections with ${provider.displayName} on or off for everyone.`
													}
													// The switch shows the saved value, so it refuses the change and asks for it instead.
													onCheckedChange={(checked, details) => {
														details.cancel();
														if (checked) {
															onToggleEnabled(provider, true);
														} else {
															onConfirmingChange({
																registrationId: provider.registrationId,
																removal: "disable",
															});
														}
													}}
												/>
											</div>
										)}
									</TableCell>
									<TableCell actions>
										{deploymentSignIn(provider) ? (
											<span className="text-sm text-muted-foreground">
												Managed by the installation
											</span>
										) : (
											<EditDeleteActions
												name={provider.displayName}
												disabled={busy}
												deleteRef={keepFocusOnPage}
												onEdit={() => onEdit(provider)}
												onDelete={() =>
													onConfirmingChange({
														registrationId: provider.registrationId,
														removal: "delete",
													})
												}
											/>
										)}
									</TableCell>
								</TableRow>
							);
						})}
					</TableBody>
				)}
			</Table>

			<ConfirmDialog
				subject={disabling ?? null}
				title={(provider) => `Disable provider “${provider.displayName}”?`}
				description={(provider) =>
					provider.use === "SIGN_IN"
						? "People cannot sign in or connect accounts with this provider until you enable it again. Existing accounts stay connected."
						: "People cannot connect new accounts until you enable this provider again. Existing accounts stay connected."
				}
				details={
					showAccounts
						? () => <DependentAccountsNotice accounts={dependentAccounts} removal="disable" />
						: undefined
				}
				detailsPending={accountsPending}
				confirmLabel="Disable provider"
				onConfirm={(provider) => onToggleEnabled(provider, false)}
				onClose={() => onConfirmingChange(null)}
			/>

			<AlertDialog
				open={deleting !== undefined}
				// Dismissal is allowed even while the DELETE is in flight (ADR 0027).
				onOpenChange={(open) => {
					if (!open) {
						onConfirmingChange(null);
					}
				}}
			>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle className="wrap-anywhere">
							Delete provider “{deleting?.displayName}”?
						</AlertDialogTitle>
						<AlertDialogDescription>
							{deleting?.use === "SIGN_IN"
								? "People who sign in with this provider will need another way to sign in."
								: "People can no longer connect accounts with this provider."}{" "}
							No accounts are deleted.
							{deleting?.seededFromEnv === true &&
								" If the server configuration still lists the provider, restarting the server can add and enable it again. To keep it off, disable it instead."}
						</AlertDialogDescription>
					</AlertDialogHeader>
					{showAccounts && (
						<DependentAccountsNotice accounts={dependentAccounts} removal="delete" />
					)}
					<AlertDialogFooter>
						<AlertDialogCancel>Cancel</AlertDialogCancel>
						{/* When the deleted row leaves, UI SDK returns focus to its neighbour. */}
						<AlertDialogAction
							variant="destructive"
							pending={isDeletePending || accountsPending}
							onClick={() => {
								if (deleting !== undefined) {
									onDelete(deleting);
								}
							}}
						>
							{isDeletePending ? "Deleting…" : "Delete provider"}
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</>
	);
}
