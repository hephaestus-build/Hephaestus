import { CircleStopIcon, Trash2Icon } from "lucide-react";
import { type ReactNode, useState } from "react";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { connectionScope, scmSettings, type ScmSettings } from "@/areas/connections/lib/settings";
import { ItemReference } from "@/integrations/items/ItemReference";
import { useScopeGlyph } from "@/integrations/registry";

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
import {
	Item,
	ItemActions,
	ItemContent,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { ScrollArea } from "@/components/ui/scroll-area";
import { Skeleton } from "@/components/ui/skeleton";
import { problemDetailOf } from "@/lib/problem-detail";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

interface RepositoryItem {
	nameWithOwner: string;
}

function StopDescription({ settings }: { settings: ScmSettings }) {
	if (settings.keepsStoppedWork) {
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
			Hephaestus stops syncing this repository. The repository on {settings.name} is not affected.
			If no other workspace on this instance still monitors it, Hephaestus also erases the work it
			mirrored from it. Practice reviews and feedback can remain. To sync it again, add it below.
		</>
	);
}

function RepositoryRow({
	repo,
	icon,
	settings,
	pending,
	onRemove,
}: {
	repo: RepositoryItem;
	icon: ReactNode;
	settings: ScmSettings;
	pending: boolean;
	onRemove: (nameWithOwner: string) => void;
}) {
	const [open, setOpen] = useState(false);
	// A GitLab Stop keeps the synced work, so it is not a destructive action there.
	const keepsWork = settings.keepsStoppedWork;
	const StopIcon = keepsWork ? CircleStopIcon : Trash2Icon;

	const handleRemove = () => {
		onRemove(repo.nameWithOwner);
	};

	return (
		<Item variant="outline" size="sm" role="listitem">
			<ItemMedia variant="icon">{icon}</ItemMedia>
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
								aria-label={`Stop monitoring ${repo.nameWithOwner}`}
							>
								<StopIcon className="size-4" />
							</Button>
						}
					/>
					<AlertDialogContent>
						<AlertDialogHeader>
							<AlertDialogTitle>Stop monitoring {repo.nameWithOwner}?</AlertDialogTitle>
							<AlertDialogDescription>
								<StopDescription settings={settings} />
							</AlertDialogDescription>
						</AlertDialogHeader>
						<AlertDialogFooter>
							<AlertDialogCancel disabled={pending}>Cancel</AlertDialogCancel>
							<AlertDialogAction
								pending={pending}
								variant={keepsWork ? "default" : "destructive"}
								onClick={handleRemove}
							>
								{pending ? "Stopping…" : "Stop monitoring"}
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
	entry: Pick<IntegrationCatalogEntry, "kind" | "scope" | "reference"> | undefined;
	state: RetainedReadState;
	addState: { status: "idle" | "pending" } | { status: "error"; error: unknown };
	removingRepository?: string;
	/** Resolves to whether the repository was added; the entered path stays for a retry until it was. */
	onAddRepository: (nameWithOwner: string) => Promise<boolean>;
	onRemoveRepository: (nameWithOwner: string) => void;
}

export function WorkspaceRepositoriesSettings({
	repositories,
	entry,
	state,
	addState,
	removingRepository,
	onAddRepository,
	onRemoveRepository,
}: WorkspaceRepositoriesSettingsProps) {
	const [repositoryInput, setRepositoryInput] = useState("");
	const settings = scmSettings(entry?.kind);
	const ScopeIcon = useScopeGlyph(entry?.kind);
	if (!entry || !settings) {
		return null;
	}
	const scope = connectionScope(entry);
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
				title={`We could not load the monitored ${scope.many}`}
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
							icon={<ScopeIcon aria-hidden />}
							settings={settings}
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
				icon={<ScopeIcon aria-hidden />}
				title={`No ${scope.many} monitored yet`}
				description={`Add a ${scope.one} below to start monitoring it for practice reviews.`}
			/>
		);
	}

	return (
		<div className="space-y-6">
			<Card>
				<CardHeader>
					<CardTitle render={<h2>Manage {scope.many}</h2>} />
					<CardDescription>
						Add or remove the {scope.many} that Hephaestus watches for practice reviews and
						conversations. The sync table above shows how recently each one synced.
					</CardDescription>
				</CardHeader>

				<CardContent className="space-y-4">
					<ItemReference to={entry.reference} level="placed" interactive={false} />
					{refreshFailure !== undefined && (
						<QueryErrorAlert
							title={`The monitored ${scope.many} may be out of date`}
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
								<FieldLabel>Add a {scope.one}</FieldLabel>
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
											{addState.status === "pending" ? "Adding…" : `Add ${scope.one}`}
										</InputGroupButton>
									</InputGroupAddon>
								</InputGroup>
								<FieldDescription>
									Enter the {scope.one} path, for example <code>{settings.pathExample}</code>.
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
