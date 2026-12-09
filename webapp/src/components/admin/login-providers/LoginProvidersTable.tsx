import { Copy, KeyRound, Pencil, Plus, Trash2 } from "lucide-react";
import { useState } from "react";

import type { LoginProviderView } from "@tumaet/hephaestus-sdk/generated/types.gen";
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
	onToggleEnabled,
	onDelete,
	onAdd,
	removedFocusId,
}: LoginProvidersTableProps) {
	// ONE delete dialog for the whole table, driven by the row it targets — a dialog per row means N
	// portals mounted for a single, rare action. It reads that row from the current list.
	const [deletingId, setDeletingId] = useState<string | null>(null);
	const deleting = providers.find((provider) => provider.registrationId === deletingId);
	const keepFocusOnPage = useFocusOnLeave(removedFocusId);

	// The delete succeeded exactly when the row leaves the list; close on that, so a *failed* delete
	// (row still present, mutation settled) keeps the dialog open to retry. A row the list no longer
	// holds, deleted or no longer readable, takes its dialog with it for good.
	if (deletingId !== null && deleting === undefined) {
		setDeletingId(null);
	}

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
												onToggleEnabled(provider, checked);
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
											onClick={() => setDeletingId(provider.registrationId)}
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

			<AlertDialog
				open={deleting !== undefined}
				// Dismissal is allowed even while the DELETE is in flight (ADR 0027).
				onOpenChange={(open) => {
					if (!open) {
						setDeletingId(null);
					}
				}}
			>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Delete login provider “{deleting?.displayName}”?</AlertDialogTitle>
						<AlertDialogDescription>
							Users will no longer be able to sign in with this provider. Existing connected
							accounts are unaffected. You cannot undo this.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<AlertDialogFooter>
						<AlertDialogCancel>Cancel</AlertDialogCancel>
						{/* When the deleted row leaves, UI SDK returns focus to its neighbour. */}
						<AlertDialogAction
							variant="destructive"
							pending={isDeletePending}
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
