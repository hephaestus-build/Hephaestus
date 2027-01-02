import { Link } from "@tanstack/react-router";
import { type SubmitEvent, useState } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import type { ProgramSummary } from "@/api/types.gen";
import { MentoringIcon } from "@/components/icons/concept-icons";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { PROGRAM_STATUS_DEFS, PROGRAM_WITHOUT_NAME } from "./program-words";

export interface ProgramsPageProps {
	workspaceSlug: string;
	state: PanelState<{ programs: readonly ProgramSummary[] }>;
	/** A new program is on its way. */
	creating: boolean;
	onCreate: (name: string) => void;
}

/** Every program of a workspace, for its admins, with a way to start a new one. */
export function ProgramsPage({ workspaceSlug, state, creating, onCreate }: ProgramsPageProps) {
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS.programs}
				description="Steps with due dates, for the members that you choose or for the whole workspace."
			/>
			{state.status === "loading" && (
				<LoadingRegion role="region" label="Loading programs">
					<div className="space-y-3">
						<Skeleton className="h-16 w-full" />
						<Skeleton className="h-16 w-full" />
					</div>
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load programs"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<>
					<CreateProgram creating={creating} onCreate={onCreate} />
					{state.programs.length === 0 ? (
						<EmptyState
							icon={<MentoringIcon />}
							title="No programs yet"
							headingLevel={2}
							description="Only workspace admins can see drafts."
						/>
					) : (
						<ul aria-label="Programs" className="flex flex-col gap-3">
							{state.programs.map((program) => (
								<li key={program.id}>
									<ProgramItem workspaceSlug={workspaceSlug} program={program} />
								</li>
							))}
						</ul>
					)}
				</>
			)}
		</PageLayout>
	);
}

function CreateProgram({ creating, onCreate }: Pick<ProgramsPageProps, "creating" | "onCreate">) {
	const [name, setName] = useState("");
	const given = name.trim();
	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		if (hasText(given) && !creating) {
			onCreate(given);
		}
	}
	return (
		<form onSubmit={submit} className="flex flex-wrap items-end gap-2">
			<Field className="w-full sm:w-64">
				<FieldLabel>Program name</FieldLabel>
				<Input value={name} onChange={(event) => setName(event.target.value)} />
			</Field>
			<Button
				type="submit"
				pending={creating}
				disabled={!hasText(given)}
				data-agent-confirm="Creates the draft of a program with this name in this workspace."
			>
				{creating ? "Creating…" : "Create program"}
			</Button>
		</form>
	);
}

function ProgramItem({
	workspaceSlug,
	program,
}: {
	workspaceSlug: string;
	program: ProgramSummary;
}) {
	return (
		<Item
			variant="outline"
			render={
				<Link
					to="/w/$workspaceSlug/admin/plans/programs/$programId"
					params={{ workspaceSlug, programId: program.id }}
				/>
			}
		>
			<ItemContent className="min-w-0">
				<ItemTitle className="wrap-anywhere">
					{hasText(program.name) ? program.name : PROGRAM_WITHOUT_NAME}
				</ItemTitle>
				<ItemDescription>
					{program.audience === "WORKSPACE" ? "For the whole workspace" : "For named people"}.
					Changed <RelativeTime value={program.updatedAt} tooltip={false} />.
				</ItemDescription>
			</ItemContent>
			<ItemActions>
				<StatusBadge def={definitionFor(PROGRAM_STATUS_DEFS, program.status)} />
			</ItemActions>
		</Item>
	);
}
