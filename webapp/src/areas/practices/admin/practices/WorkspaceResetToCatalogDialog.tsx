import { CircleAlert } from "lucide-react";
import { useState } from "react";
import { WorkspaceExpectation, type Answer, reasonProblem } from "./WorkspaceExpectation";

import type { GroupDefinition, PracticeDefinition, PracticeReleaseProposal } from "@/api/types.gen";
import { definitionDifferences } from "@/areas/practices/admin/practices/practice-definition-fields";
import { PracticeDefinitionFieldValue } from "@/areas/practices/admin/practices/PracticeDefinitionFieldValue";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PracticePackageChanges } from "@/components/practice-vocabulary/PracticePackageChanges";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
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
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import { PRACTICE_DEFINITION_FIELDS } from "@/lib/practice-definition";
import { PracticeChange } from "./PracticeChange";

export type ResetComparison =
	| {
			kind: "practice";
			current: PracticeDefinition;
			offered: PracticeDefinition;
			packageChanges?: PracticeReleaseProposal["packageChanges"];
			workflow?: { current: string; offered: string };
			needsExpectation?: boolean;
			tag?: string;
			blockedReason?: string;
	  }
	| { kind: "group"; current: GroupDefinition; offered: GroupDefinition };

export type ResetToCatalogState = PanelState<{ comparison: ResetComparison }>;

export interface WorkspaceResetToCatalogDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	name: string;
	state: ResetToCatalogState;
	pending: boolean;
	stale: boolean;
	onConfirm: (answer?: Answer) => void;
}

const GROUP_FIELDS = [
	{ key: "name", label: "Name" },
	{ key: "description", label: "Description" },
	{ key: "icon", label: "Icon" },
	{ key: "color", label: "Color" },
] as const satisfies readonly { key: keyof GroupDefinition; label: string }[];

interface Difference {
	label: string;
	current: React.ReactNode;
	offered: React.ReactNode;
}

function differences(comparison: ResetComparison): Difference[] {
	if (comparison.kind === "practice") {
		const { current, offered } = comparison;
		const fields: Difference[] = definitionDifferences(current, offered).map((field) => ({
			label: PRACTICE_DEFINITION_FIELDS[field].label,
			current: <PracticeDefinitionFieldValue definition={current} field={field} />,
			offered: <PracticeDefinitionFieldValue definition={offered} field={field} />,
		}));
		if (comparison.workflow && comparison.workflow.current !== comparison.workflow.offered) {
			fields.push({ label: "Workflow", ...comparison.workflow });
		}
		return fields;
	}
	const { current, offered } = comparison;
	return GROUP_FIELDS.filter(({ key }) => current[key] !== offered[key]).map(({ key, label }) => ({
		label,
		current: <span className="text-xs">{current[key] ?? "Not set"}</span>,
		offered: <span className="text-xs">{offered[key] ?? "Not set"}</span>,
	}));
}

export function WorkspaceResetToCatalogDialog({
	open,
	onOpenChange,
	name,
	state,
	pending,
	stale,
	onConfirm,
}: WorkspaceResetToCatalogDialogProps) {
	const ready = state.status === "ready" ? state : undefined;
	const comparison = ready?.comparison.kind === "practice" ? ready.comparison : undefined;
	const [answer, setAnswer] = useState<Answer>({ reason: "" });
	const [seen, remember] = useState(comparison?.tag);
	if (seen !== comparison?.tag) {
		remember(comparison?.tag);
		setAnswer({ reason: answer.reason });
	}
	if (!open && (answer.reason !== "" || answer.expectation !== undefined)) {
		setAnswer({ reason: "" });
	}
	const ask = comparison?.needsExpectation === true;
	const blocked = comparison?.blockedReason;
	const missing =
		ask && (answer.expectation === undefined || reasonProblem(answer.reason) !== null);
	const packages = comparison?.packageChanges;
	const rows = ready ? differences(ready.comparison) : [];
	const unchanged = rows.length === 0 && !packages;
	const practice = ready?.comparison.kind !== "group";
	return (
		<AlertDialog open={open} onOpenChange={onOpenChange}>
			<AlertDialogContent className="data-[size=default]:sm:max-w-3xl">
				<AlertDialogHeader>
					<AlertDialogTitle>Reset “{name}” to the catalog?</AlertDialogTitle>
					<AlertDialogDescription>
						{practice
							? "The catalog’s version is saved as a new version of this practice. Earlier versions and their observations stay."
							: "The catalog’s details replace this group’s. Its practices stay where they are."}
					</AlertDialogDescription>
				</AlertDialogHeader>

				<div className="max-h-[60vh] min-w-0 space-y-3 overflow-auto">
					{stale && (
						<Alert variant="warning" role="alert">
							<CircleAlert />
							<AlertTitle>The catalog or this workspace changed</AlertTitle>
							<AlertDescription>
								This is the current comparison. Nothing was reset.
							</AlertDescription>
						</Alert>
					)}
					{state.status === "loading" && (
						<div className="space-y-2" aria-hidden>
							<Skeleton className="h-8 w-full" />
							<Skeleton className="h-16 w-full" />
							<Skeleton className="h-16 w-full" />
						</div>
					)}
					{state.status === "error" && (
						<QueryErrorAlert
							error={state.error}
							title="We could not load the catalog’s version"
							pending={state.pending}
							onRetry={state.onRetry}
						/>
					)}
					{packages && (
						<Alert variant="warning">
							<AlertTitle>
								{packages.after == null
									? "Resetting removes the workflow package from this practice"
									: "Resetting changes the workflow package"}
							</AlertTitle>
							<AlertDescription>
								<PracticePackageChanges changes={packages} />
							</AlertDescription>
						</Alert>
					)}
					{ready && unchanged && (
						<p className="text-sm text-muted-foreground">Nothing differs from the catalog.</p>
					)}
					{ready && rows.length > 0 && (
						<div role="group" aria-label="What the reset changes" className="divide-y">
							{rows.map((row) => (
								<PracticeChange
									key={row.label}
									label={row.label}
									versions={[
										{ label: "Yours", value: row.current },
										{ label: "Catalog", value: row.offered },
									]}
								/>
							))}
						</div>
					)}
					{blocked !== undefined && <p>{blocked}</p>}
					{ask && (
						<WorkspaceExpectation
							name={name}
							answer={answer}
							onChange={setAnswer}
							disabled={pending}
						/>
					)}
				</div>

				<AlertDialogFooter>
					<AlertDialogCancel disabled={pending}>Keep yours</AlertDialogCancel>
					<AlertDialogAction
						pending={pending}
						variant="destructive"
						disabled={!ready || unchanged || pending || missing || blocked !== undefined}
						onClick={() => onConfirm(ask ? { ...answer, reason: answer.reason.trim() } : undefined)}
					>
						{pending ? "Resetting…" : "Reset to catalog"}
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}
