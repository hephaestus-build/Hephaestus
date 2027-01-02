import { AlertCircle, UserRoundX } from "lucide-react";
import { useId, useState } from "react";
import type { ProviderReference } from "@/api/types.gen";
import { LoadingRegion } from "@/components/ui/loading-region";
import type { IdentityLabels } from "@/domain/people/identity-labels";
import type { LoadState } from "@/lib/panel-state";

import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogClose,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldLabel,
	FieldTitle,
} from "@/components/ui/field";
import { SearchInput } from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { Skeleton } from "@/components/ui/skeleton";
import { hasText } from "@/lib/text";

/** A current member whose account is active: the only kind of member who can become the owner. */
export interface OwnerCandidate {
	accountId: string;
	name: string;
	identities: ProviderReference[];
	/** The member's role now, in words. */
	role: string;
}

export interface AppointOwnerDialogProps {
	identityLabels: Pick<IdentityLabels, "Scope" | "candidate">;
	/** The workspace without an owner; `null` keeps the dialog closed. */
	workspace: { workspaceSlug: string; displayName: string } | null;
	candidates: readonly OwnerCandidate[];
	/** Further candidates that the list does not show; a search finds them. */
	unlisted?: number;
	state: LoadState;
	search: string;
	onSearchChange: (search: string) => void;
	pending: boolean;
	/** The server's refusal, shown while the dialog is open. */
	errorMessage?: string;
	onOpenChange: (open: boolean) => void;
	onConfirm: (accountId: string) => void;
}

/**
 * An instance admin makes one current member the owner of a workspace that lost its last owner,
 * for example through an account deletion. The member gets every owner right at once.
 */
export function AppointOwnerDialog({ workspace, onOpenChange, ...form }: AppointOwnerDialogProps) {
	return (
		<Dialog open={workspace !== null} onOpenChange={onOpenChange}>
			<DialogContent className="sm:max-w-lg">
				{workspace !== null && (
					<AppointOwnerForm key={workspace.workspaceSlug} workspace={workspace} {...form} />
				)}
			</DialogContent>
		</Dialog>
	);
}

function AppointOwnerForm({
	identityLabels,
	workspace,
	candidates,
	unlisted = 0,
	state,
	search,
	onSearchChange,
	pending,
	errorMessage,
	onConfirm,
}: Omit<AppointOwnerDialogProps, "workspace" | "onOpenChange"> & {
	workspace: NonNullable<AppointOwnerDialogProps["workspace"]>;
}) {
	const searchId = useId();
	const [chosen, setChosen] = useState<string>();
	// A search can hide the chosen member: only a member on screen can be appointed.
	const selected =
		state.status === "ready"
			? candidates.find((candidate) => candidate.accountId === chosen)
			: undefined;

	return (
		<form
			className="grid gap-4"
			onSubmit={(event) => {
				event.preventDefault();
				if (selected !== undefined) {
					onConfirm(selected.accountId);
				}
			}}
		>
			<DialogHeader>
				<DialogTitle>Appoint an owner of {workspace.displayName}</DialogTitle>
				<DialogDescription>
					This workspace has no active owner. Choose a current member. The owner can delete the
					workspace and, while it is active, change the role of anyone in it.
				</DialogDescription>
			</DialogHeader>

			<Label htmlFor={searchId} className="sr-only">
				Search members
			</Label>
			<SearchInput
				id={searchId}
				placeholder="Search by name or username…"
				value={search}
				onChange={(event) => onSearchChange(event.target.value)}
			/>

			<CandidateList
				identityLabels={identityLabels}
				candidates={candidates}
				unlisted={unlisted}
				state={state}
				hasSearch={hasText(search.trim())}
				value={selected?.accountId}
				onValueChange={setChosen}
				disabled={pending}
			/>

			{hasText(errorMessage) && (
				<Alert variant="destructive">
					<AlertCircle />
					<AlertDescription>{errorMessage}</AlertDescription>
				</Alert>
			)}

			<DialogFooter>
				<DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
				<Button type="submit" pending={pending} disabled={selected === undefined}>
					{selected === undefined ? "Appoint owner" : `Make ${selected.name} the owner`}
				</Button>
			</DialogFooter>
		</form>
	);
}

function CandidateList({
	identityLabels,
	candidates,
	unlisted,
	state,
	hasSearch,
	value,
	onValueChange,
	disabled,
}: Pick<AppointOwnerDialogProps, "identityLabels"> & {
	candidates: readonly OwnerCandidate[];
	unlisted: number;
	state: LoadState;
	hasSearch: boolean;
	value: string | undefined;
	onValueChange: (accountId: string) => void;
	disabled: boolean;
}) {
	const idPrefix = useId();
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load the members" {...state} />;
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading members">
				<div className="grid gap-2">
					<Skeleton className="h-12 w-full" />
					<Skeleton className="h-12 w-full" />
					<Skeleton className="h-12 w-full" />
				</div>
			</LoadingRegion>
		);
	}
	if (candidates.length === 0) {
		return (
			<EmptyState
				icon={<UserRoundX />}
				title={hasSearch ? "No member matches your search" : "No member can become the owner"}
				description="Only a current member whose account is active can become the owner."
			/>
		);
	}
	return (
		<div className="grid gap-2">
			<identityLabels.Scope items={candidates.flatMap((candidate) => candidate.identities)}>
				<RadioGroup
					value={value ?? null}
					onValueChange={onValueChange}
					disabled={disabled}
					aria-label="Members"
					className="max-h-72 overflow-y-auto"
				>
					{candidates.map((candidate) => (
						<FieldLabel key={candidate.accountId} htmlFor={`${idPrefix}-${candidate.accountId}`}>
							<Field orientation="horizontal">
								<FieldContent>
									<FieldTitle>{candidate.name}</FieldTitle>
									<FieldDescription>
										{candidate.role}
										{candidate.identities.length > 0 && (
											<> · {identityLabels.candidate(candidate.identities)}</>
										)}
									</FieldDescription>
								</FieldContent>
								<RadioGroupItem
									id={`${idPrefix}-${candidate.accountId}`}
									value={candidate.accountId}
								/>
							</Field>
						</FieldLabel>
					))}
				</RadioGroup>
			</identityLabels.Scope>
			{unlisted > 0 && (
				<p className="text-sm text-muted-foreground">
					{unlisted === 1 ? "1 more member is" : `${unlisted} more members are`} not listed. Search
					by name to find them.
				</p>
			)}
		</div>
	);
}
