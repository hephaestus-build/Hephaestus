import { cn } from "cn";
import { type ReactNode, useId, useState } from "react";

import type { GitLabRepositorySelection } from "@/api/types.gen";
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
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

type ProjectSelection = GitLabRepositorySelection["repositorySelection"];

interface WorkspaceGitLabProjectSelectionProps {
	/** The choice as the server stores it; absent until it reads. */
	selection: ProjectSelection | undefined;
	state: RetainedReadState;
	saveState: { status: "idle" | "pending" } | { status: "error"; error: unknown };
	/** Resolves once the server answered; the shown choice follows the server, not the request. */
	onSelectionChange: (selection: ProjectSelection) => Promise<boolean>;
}

/**
 * Whether a GitLab workspace picks up new projects from its group. The radio shows the stored
 * choice until the server confirms a change, and widening asks first.
 */
export function WorkspaceGitLabProjectSelection({
	selection,
	state,
	saveState,
	onSelectionChange,
}: WorkspaceGitLabProjectSelectionProps) {
	const id = useId();
	const pending = saveState.status === "pending";
	const refreshFailure = state.status === "ready" ? state.refreshFailure : undefined;
	const [confirmingWidening, setConfirmingWidening] = useState(false);
	// The question exists only while the stored choice is SELECTED. `onOpenChange` reports what the
	// dialog asks for, not a change of the `open` prop, so a change read from the server withdraws the
	// question here, during render. Otherwise it would come back the next time the choice reads SELECTED.
	if (confirmingWidening && selection !== "SELECTED") {
		setConfirmingWidening(false);
	}

	const choose = (next: ProjectSelection) => {
		if (pending || next === selection) {
			return;
		}
		if (next === "ALL") {
			setConfirmingWidening(true);
			return;
		}
		void onSelectionChange(next);
	};

	const widen = async () => {
		await onSelectionChange("ALL");
		setConfirmingWidening(false);
	};

	let body: ReactNode;
	if (state.status === "loading") {
		body = (
			<div className="grid gap-3" aria-busy="true">
				<span className="sr-only">Loading the project choice…</span>
				{["w-44", "w-52"].map((width) => (
					<div key={width} className="flex items-start gap-3" aria-hidden>
						<Skeleton className="size-4 shrink-0 rounded-full" />
						<div className="flex min-w-0 flex-col gap-1.5">
							<Skeleton className={cn("h-4", width)} />
							<Skeleton className="h-3 w-full max-w-72" />
						</div>
					</div>
				))}
			</div>
		);
	} else if (state.status === "error") {
		body = (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the project choice"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	} else if (selection === undefined) {
		body = null;
	} else {
		body = (
			<>
				<RadioGroup
					value={selection}
					// The radio shows the stored choice, so it refuses the change and asks for it instead.
					onValueChange={(value, details) => {
						details.cancel();
						choose(value);
					}}
					disabled={pending}
					aria-label="Projects to follow"
					data-agent-confirm="Changes which projects of the GitLab group this workspace follows."
				>
					<Field orientation="horizontal">
						<RadioGroupItem id={`${id}-all`} value="ALL" />
						<FieldContent className="min-w-0">
							<FieldLabel htmlFor={`${id}-all`}>All projects in the group</FieldLabel>
							<FieldDescription>
								Hephaestus automatically adds projects it finds later in this group. Projects you
								stopped stay stopped.
							</FieldDescription>
						</FieldContent>
					</Field>
					<Field orientation="horizontal">
						<RadioGroupItem id={`${id}-selected`} value="SELECTED" />
						<FieldContent className="min-w-0">
							<FieldLabel htmlFor={`${id}-selected`}>Only the projects listed below</FieldLabel>
							<FieldDescription>
								New projects in the group are not added. To change the list, use Manage repositories
								below.
							</FieldDescription>
						</FieldContent>
					</Field>
				</RadioGroup>
				{/* Exists before its words change, so a screen reader hears the save start. While idle it
				    is out of the flex flow, so the empty region adds no gap. */}
				<p
					role="status"
					className={cn(
						"flex items-center gap-2 text-sm text-muted-foreground",
						!pending && "sr-only",
					)}
				>
					{pending && (
						<>
							<Spinner className="size-4" />
							Saving the project choice…
						</>
					)}
				</p>
				{saveState.status === "error" && (
					<QueryErrorAlert error={saveState.error} title="We could not change the project choice" />
				)}
			</>
		);
	}

	return (
		<Card className="max-w-full">
			<CardHeader>
				<CardTitle render={<h2>Projects to follow</h2>} />
				<CardDescription>
					Choose whether new projects in the GitLab group are added to this workspace. With only the
					listed projects, members come from those projects and the subgroups that contain them,
					after the next successful sync. Teams and work that is already synced stay.
				</CardDescription>
			</CardHeader>
			<CardContent className="flex flex-col gap-4">
				{refreshFailure !== undefined && (
					<QueryErrorAlert title="The project choice may be out of date" {...refreshFailure} />
				)}
				{body}
			</CardContent>
			<AlertDialog
				open={confirmingWidening}
				onOpenChange={(open) => {
					if (!open && !pending) {
						setConfirmingWidening(false);
					}
				}}
			>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Add new projects from the group?</AlertDialogTitle>
						<AlertDialogDescription>
							From now on, Hephaestus adds the projects it finds in the group, including projects
							created later. Projects you stopped stay stopped until you add them again. Workspace
							members also come from the whole group after the next successful sync.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<AlertDialogFooter>
						<AlertDialogCancel disabled={pending}>Cancel</AlertDialogCancel>
						<AlertDialogAction
							pending={pending}
							onClick={() => {
								void widen();
							}}
						>
							{pending ? "Saving…" : "Add new projects"}
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</Card>
	);
}
