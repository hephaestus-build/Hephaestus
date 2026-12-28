import { CircleStopIcon, FolderGitIcon, Trash2Icon } from "lucide-react";
import { type ReactNode, useState } from "react";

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
	AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import {
	InputGroup,
	InputGroupAddon,
	InputGroupButton,
	InputGroupInput,
} from "@/components/ui/input-group";
import { Item, ItemActions, ItemContent, ItemGroup, ItemTitle } from "@/components/ui/item";
import { ScrollArea } from "@/components/ui/scroll-area";
import { Skeleton } from "@/components/ui/skeleton";
import { problemDetailOf } from "@/lib/problem-detail";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

interface RepositoryItem {
	nameWithOwner: string;
}

type ScmProvider = "GITHUB" | "GITLAB";

function StopDescription({
	provider,
	providerLabel,
}: {
	provider: ScmProvider | undefined;
	providerLabel: string;
}) {
	if (provider === "GITLAB") {
		return (
			<>
				Hephaestus stops syncing this project and leaves it out when it finds new projects in the
				group. The project on GitLab is not affected. This workspace keeps the work Hephaestus
				already synced from it, under Stopped projects, until you remove it there. To sync it again,
				add it below with its current path.
			</>
		);
	}
	return (
		<>
			Hephaestus stops syncing this repository. The repository on {providerLabel} is not affected.
			If no other workspace on this instance still monitors it, Hephaestus also erases the work it
			mirrored from it. Practice reviews and feedback can remain. To sync it again, add it below.
		</>
	);
}

function RepositoryRow({
	repo,
	provider,
	providerLabel,
	pending,
	onRemove,
}: {
	repo: RepositoryItem;
	provider: ScmProvider | undefined;
	providerLabel: string;
	pending: boolean;
	onRemove: (nameWithOwner: string) => void;
}) {
	const [open, setOpen] = useState(false);
	// A GitLab Stop keeps the synced work, so it is not a destructive action there.
	const keepsWork = provider === "GITLAB";
	const StopIcon = keepsWork ? CircleStopIcon : Trash2Icon;
	const stopLabel = keepsWork ? "Stop monitoring" : "Stop and erase";

	const handleRemove = () => {
		onRemove(repo.nameWithOwner);
	};

	return (
		<Item variant="outline" size="sm" role="listitem">
			<ItemContent>
				<ItemTitle className="truncate font-mono" title={repo.nameWithOwner}>
					{repo.nameWithOwner}
				</ItemTitle>
			</ItemContent>
			<ItemActions>
				<AlertDialog
					open={open}
					onOpenChange={(next) => {
						if (next || !pending) {
							setOpen(next);
						}
					}}
				>
					<AlertDialogTrigger
						render={
							<Button
								variant="outline"
								size="icon"
								aria-label={`${stopLabel} ${repo.nameWithOwner}`}
							>
								<StopIcon className="size-4" />
							</Button>
						}
					/>
					<AlertDialogContent>
						<AlertDialogHeader>
							<AlertDialogTitle>
								{stopLabel} {repo.nameWithOwner}?
							</AlertDialogTitle>
							<AlertDialogDescription>
								<StopDescription provider={provider} providerLabel={providerLabel} />
							</AlertDialogDescription>
						</AlertDialogHeader>
						<AlertDialogFooter>
							<AlertDialogCancel disabled={pending}>Cancel</AlertDialogCancel>
							<AlertDialogAction
								pending={pending}
								variant={keepsWork ? "default" : "destructive"}
								onClick={handleRemove}
							>
								{pending ? "Stopping…" : stopLabel}
							</AlertDialogAction>
						</AlertDialogFooter>
					</AlertDialogContent>
				</AlertDialog>
			</ItemActions>
		</Item>
	);
}

interface WorkspaceRepositoriesSettingsProps {
	repositories: RepositoryItem[];
	provider?: ScmProvider;
	providerLabel?: string;
	state: RetainedReadState;
	addState: { status: "idle" | "pending" } | { status: "error"; error: unknown };
	removingRepository?: string;
	/** Resolves to whether the repository was added; the entered path stays for a retry until it was. */
	onAddRepository: (nameWithOwner: string) => Promise<boolean>;
	onRemoveRepository: (nameWithOwner: string) => void;
}

export function WorkspaceRepositoriesSettings({
	repositories,
	provider,
	providerLabel = "GitHub or GitLab",
	state,
	addState,
	removingRepository,
	onAddRepository,
	onRemoveRepository,
}: WorkspaceRepositoriesSettingsProps) {
	const [repositoryInput, setRepositoryInput] = useState("");
	const isValidInput = repositoryInput.includes("/");

	const handleAddRepository = async () => {
		if (!isValidInput || addState.status === "pending") {
			return;
		}
		const submitted = repositoryInput;
		if (await onAddRepository(submitted)) {
			// A path entered after this one was submitted is a new draft, not the added repository.
			setRepositoryInput((current) => (current === submitted ? "" : current));
		}
	};

	const hasRepositories = repositories.length > 0;
	const refreshFailure = state.status === "ready" ? state.refreshFailure : undefined;
	// Add is offered beside a list that reads, even an empty one. The path typed into it stays while
	// the list cannot be read, for when it reads again.
	const canAdd = state.status === "ready";

	let list: ReactNode;
	if (state.status === "loading") {
		list = (
			<ItemGroup>
				{Array.from({ length: 3 }, (_, index) => (
					<Item key={index} variant="outline" size="sm" role="listitem">
						<ItemContent>
							<Skeleton className="h-5 w-48" />
						</ItemContent>
						<ItemActions>
							<Skeleton className="size-8 rounded-lg" />
						</ItemActions>
					</Item>
				))}
			</ItemGroup>
		);
	} else if (state.status === "error") {
		list = (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the monitored repositories"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	} else if (hasRepositories) {
		list = (
			<ScrollArea viewportClassName="max-h-80">
				<ItemGroup className="pr-3">
					{repositories.map((repo) => (
						<RepositoryRow
							key={repo.nameWithOwner}
							repo={repo}
							provider={provider}
							providerLabel={providerLabel}
							pending={removingRepository === repo.nameWithOwner}
							onRemove={onRemoveRepository}
						/>
					))}
				</ItemGroup>
			</ScrollArea>
		);
	} else {
		list = (
			<EmptyState
				variant="plain"
				icon={<FolderGitIcon />}
				title="No repositories monitored yet"
				description="Add a repository below to start monitoring it for practice reviews."
			/>
		);
	}

	return (
		<div className="space-y-6">
			<Card>
				<CardHeader>
					<CardTitle render={<h2>Manage repositories</h2>} />
					<CardDescription>
						Add or remove the repositories that Hephaestus watches for practice reviews and
						conversations. The sync table above shows how recently each one synced.
					</CardDescription>
				</CardHeader>

				<CardContent className="space-y-4">
					{refreshFailure !== undefined && (
						<QueryErrorAlert
							title="The monitored repositories may be out of date"
							{...refreshFailure}
						/>
					)}
					{list}

					{canAdd && (
						<form
							onSubmit={(event) => {
								event.preventDefault();
								void handleAddRepository();
							}}
						>
							<Field invalid={addState.status === "error"}>
								<FieldLabel>Add a repository</FieldLabel>
								<InputGroup>
									<InputGroupInput
										value={repositoryInput}
										onChange={(e) => setRepositoryInput(e.target.value)}
										disabled={addState.status === "pending"}
										autoComplete="off"
									/>
									<InputGroupAddon align="inline-end">
										<InputGroupButton
											type="submit"
											variant="default"
											disabled={!isValidInput || addState.status === "pending"}
										>
											Add repository
										</InputGroupButton>
									</InputGroupAddon>
								</InputGroup>
								<FieldDescription>
									Enter the repository as <code>owner/name</code>.
								</FieldDescription>
								{addState.status === "error" && (
									<FieldError match>{problemDetailOf(addState.error)}</FieldError>
								)}
							</Field>
						</form>
					)}
				</CardContent>
			</Card>
		</div>
	);
}
