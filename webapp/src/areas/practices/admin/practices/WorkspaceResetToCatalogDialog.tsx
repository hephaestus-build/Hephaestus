import { CircleAlert } from "lucide-react";

import type { GroupDefinition, PracticeDefinition } from "@/api/types.gen";
import { definitionDifferences } from "@/areas/practices/admin/practices/practice-definition-fields";
import { PracticeDefinitionFieldValue } from "@/areas/practices/admin/practices/PracticeDefinitionFieldValue";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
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
	| { kind: "practice"; current: PracticeDefinition; offered: PracticeDefinition }
	| { kind: "group"; current: GroupDefinition; offered: GroupDefinition };

export type ResetToCatalogState = PanelState<{ comparison: ResetComparison }>;

export interface WorkspaceResetToCatalogDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	name: string;
	state: ResetToCatalogState;
	pending: boolean;
	stale: boolean;
	onConfirm: () => void;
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
		return definitionDifferences(current, offered).map((field) => ({
			label: PRACTICE_DEFINITION_FIELDS[field].label,
			current: <PracticeDefinitionFieldValue definition={current} field={field} />,
			offered: <PracticeDefinitionFieldValue definition={offered} field={field} />,
		}));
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
	const rows = ready ? differences(ready.comparison) : [];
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
					{ready &&
						(rows.length === 0 ? (
							<p className="text-sm text-muted-foreground">Nothing differs from the catalog.</p>
						) : (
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
						))}
				</div>

				<AlertDialogFooter>
					<AlertDialogCancel disabled={pending}>Keep yours</AlertDialogCancel>
					<AlertDialogAction
						pending={pending}
						variant="destructive"
						disabled={!ready || rows.length === 0 || pending}
						onClick={onConfirm}
					>
						{pending ? "Resetting…" : "Reset to catalog"}
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}
