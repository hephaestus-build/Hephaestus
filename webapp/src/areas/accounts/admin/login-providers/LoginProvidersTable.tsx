import { Copy, KeyRound, Pencil, Plus, Trash2 } from "lucide-react";

import type { LoginProviderView } from "@/api/types.gen";
import {
	type DependentAccounts,
	DependentAccountsNotice,
	type ProviderRemoval,
} from "@/areas/accounts/admin/login-providers/DependentAccountsNotice";
import { ConfirmDialog } from "@/components/common/ConfirmDialog";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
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
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	Empty,
	EmptyContent,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";
import { InputGroup, InputGroupButton, InputGroupInput } from "@/components/ui/input-group";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { copyToClipboard } from "@/lib/clipboard";
import { getProviderLabel } from "@/lib/provider/provider-labels";

/** The open confirmation. It names its provider by id, so it reads the row of the current list. */
export interface ProviderConfirm {
	registrationId: string;
	removal: ProviderRemoval;
}

interface LoginProvidersTableProps {
	providers: LoginProviderView[];
	loading: boolean;
	isError: boolean;
	/** The thrown query error, surfaced through the shared error alert. */
	error?: unknown;
	/** Refetch the provider list after a failure. */
	onRetry?: () => void;
	pending: boolean;
	mutatingIds: ReadonlySet<string>;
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

const SKELETON_ROWS = ["a", "b", "c"];

export function LoginProvidersTable({
	providers,
	loading,
	isError,
	error,
	onRetry,
	pending,
	mutatingIds,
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
		(provider) => provider.registrationId === confirming?.registrationId,
	);
	const deleting = confirming?.removal === "delete" ? target : undefined;
	const disabling = confirming?.removal === "disable" ? target : undefined;
	const keepFocusOnPage = useFocusOnLeave(removedFocusId);

	const isDeletePending = deleting !== undefined && mutatingIds.has(deleting.registrationId);

	if (isError) {
		return (
			<QueryErrorAlert
				error={error}
				title="We could not load login providers"
				pending={pending}
				onRetry={onRetry}
				retryRef={keepFocusOnPage}
			/>
		);
	}

	if (loading) {
		return <LoadingRows />;
	}

	if (providers.length === 0) {
		return (
			<Empty variant="outlined">
				<EmptyHeader>
					<EmptyMedia variant="icon">
						<KeyRound aria-hidden />
					</EmptyMedia>
					<EmptyTitle>No login providers yet</EmptyTitle>
					<EmptyDescription>
						Add one so users can sign in, or connect a Slack or Outline account in User settings.
					</EmptyDescription>
				</EmptyHeader>
				{onAdd && (
					<EmptyContent>
						<Button onClick={onAdd}>
							<Plus className="size-4" aria-hidden />
							Add provider
						</Button>
					</EmptyContent>
				)}
			</Empty>
		);
	}

	return (
		<>
			<Table aria-label="Sign-in providers">
				<TableHeader>
					<TableRow>
						<TableHead>Provider</TableHead>
						<TableHead>Type</TableHead>
						<TableHead>Redirect URI</TableHead>
						<TableHead>Enabled</TableHead>
						<TableHead className="text-right">Actions</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					{providers.map((provider) => {
						const busy = mutatingIds.has(provider.registrationId);
						const redirectInputId = `lp-redirect-${provider.registrationId}`;
						return (
							<TableRow key={provider.registrationId}>
								<TableCell>
									<div className="font-medium">{provider.displayName}</div>
									<div className="text-xs text-muted-foreground">
										{provider.registrationId}
										{provider.seededFromEnv === true && (
											<Badge variant="outline" className="ml-2 align-middle">
												Seeded
											</Badge>
										)}
									</div>
									<div className="text-xs text-muted-foreground">{provider.baseUrl}</div>
								</TableCell>
								<TableCell>
									<Badge variant="secondary">
										{getProviderLabel(provider.type, "Another provider")}
									</Badge>
								</TableCell>
								<TableCell>
									<InputGroup className="max-w-[24rem]">
										<InputGroupInput
											id={redirectInputId}
											readOnly
											value={provider.redirectUri}
											aria-label={`Redirect URI for ${provider.displayName}`}
											onFocus={(event) => event.currentTarget.select()}
										/>
										<Tooltip>
											<TooltipTrigger
												render={
													<InputGroupButton
														size="icon-xs"
														aria-label={`Copy redirect URI for ${provider.displayName}`}
														onClick={() =>
															copyToClipboard(provider.redirectUri, "Redirect URI copied")
														}
													>
														<Copy aria-hidden />
													</InputGroupButton>
												}
											/>
											<TooltipContent>Copy redirect URI</TooltipContent>
										</Tooltip>
									</InputGroup>
								</TableCell>
								<TableCell>
									<div className="flex items-center gap-2">
										<Switch
											checked={provider.enabled}
											pending={busy}
											aria-busy={busy}
											aria-label={`${provider.enabled === true ? "Disable" : "Enable"} ${provider.displayName}`}
											data-agent-confirm={`Turns sign-in with ${provider.displayName} on or off for everyone.`}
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
								</TableCell>
								<TableCell className="text-right">
									<div className="flex justify-end gap-1">
										<Button
											type="button"
											variant="ghost"
											size="icon"
											aria-label={`Edit ${provider.displayName}`}
											disabled={busy}
											onClick={() => onEdit(provider)}
										>
											<Pencil className="size-4" aria-hidden />
										</Button>
										{/* Focusable while busy: a confirmation dismissed mid-delete returns focus here. */}
										<Button
											ref={keepFocusOnPage}
											type="button"
											variant="ghost"
											size="icon"
											aria-label={`Delete ${provider.displayName}`}
											disabled={busy}
											focusableWhenDisabled
											onClick={() =>
												onConfirmingChange({
													registrationId: provider.registrationId,
													removal: "delete",
												})
											}
										>
											<Trash2 className="size-4 text-destructive" aria-hidden />
										</Button>
									</div>
								</TableCell>
							</TableRow>
						);
					})}
				</TableBody>
			</Table>

			<ConfirmDialog
				subject={disabling ?? null}
				title={(provider) => `Disable login provider “${provider.displayName}”?`}
				description="Nobody can sign in or connect an account with this provider until you enable it again. Existing connected accounts stay connected."
				details={() => <DependentAccountsNotice accounts={dependentAccounts} removal="disable" />}
				detailsPending={dependentAccounts.status === "loading"}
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
							Delete login provider “{deleting?.displayName}”?
						</AlertDialogTitle>
						<AlertDialogDescription>
							Nobody can sign in or connect an account with this provider after that. No account is
							deleted, but people who sign in with this provider need another one. If the
							configuration of the server still sets this provider, the next start of the server can
							add it again and turn it on. To keep it off, disable it instead.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<DependentAccountsNotice accounts={dependentAccounts} removal="delete" />
					<AlertDialogFooter>
						<AlertDialogCancel>Cancel</AlertDialogCancel>
						{/* When the deleted row leaves, UI SDK returns focus to its neighbour. */}
						<AlertDialogAction
							variant="destructive"
							pending={isDeletePending || dependentAccounts.status === "loading"}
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

/** Skeleton rows in the real table shell, so the layout does not jump when the data lands. */
function LoadingRows() {
	return (
		<Table aria-label="Sign-in providers">
			<TableHeader>
				<TableRow>
					<TableHead>Provider</TableHead>
					<TableHead>Type</TableHead>
					<TableHead>Redirect URI</TableHead>
					<TableHead>Enabled</TableHead>
					<TableHead className="text-right">Actions</TableHead>
				</TableRow>
			</TableHeader>
			<TableBody>
				{SKELETON_ROWS.map((id) => (
					<TableRow key={`loading-${id}`}>
						<TableCell>
							<Skeleton className="h-4 w-32" />
							<Skeleton className="mt-2 h-3 w-20" />
						</TableCell>
						<TableCell>
							<Skeleton className="h-5 w-16" />
						</TableCell>
						<TableCell>
							<Skeleton className="h-8 w-64" />
						</TableCell>
						<TableCell>
							<Skeleton className="h-5 w-9" />
						</TableCell>
						<TableCell>
							<div className="flex justify-end gap-1">
								<Skeleton className="size-8" />
								<Skeleton className="size-8" />
							</div>
						</TableCell>
					</TableRow>
				))}
			</TableBody>
		</Table>
	);
}
