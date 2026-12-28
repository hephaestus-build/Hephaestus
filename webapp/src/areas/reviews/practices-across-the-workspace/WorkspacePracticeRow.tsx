import { ClipboardCheckIcon } from "lucide-react";
import type { ReactNode } from "react";

import type { Standing, WorkspaceSplit } from "@/api/types.gen";
import { Checkbox } from "@/components/ui/checkbox";
import { TableRow, TableCell, TableHead } from "@/components/ui/table";
import { itemKindIcon, itemKindLabel } from "@/lib/item-kinds";
import { PracticeResultCells, type PracticeResults } from "./PracticeResultCells";

import { hasText } from "@/lib/text";

import { splitTotalText } from "./across-workspace-copy";
import { WorkspaceSplitBar } from "./WorkspaceSplitBar";

interface WorkspacePracticeRowProps {
	sending?: ReactNode;
	version?: ReactNode;
	outcomes?: PracticeResults;
	showResults?: boolean;
	name: string;
	kind?: string;
	/** A link whose visible text is the practice name. */
	link: ReactNode;
	description?: string | null;
	metadata?: ReactNode;
	yourStanding?: Standing;
	/** Workspace standing as admitted by the server's small-count policy. */
	split?: WorkspaceSplit;
	quietSplit?: boolean;
	state?: ReactNode;
	actions?: ReactNode;
	selection?: { checked: boolean; onChange: (checked: boolean) => void };
}

/** A practice in its workspace group, with optional management controls. */
export function WorkspacePracticeRow({
	name,
	sending,
	version,
	outcomes,
	showResults: resultsColumn,
	kind,
	link,
	description,
	metadata,
	yourStanding,
	split,
	quietSplit,
	state,
	actions,
	selection,
}: WorkspacePracticeRowProps) {
	const showResults = resultsColumn ?? outcomes !== undefined;
	const Icon = kind === undefined ? ClipboardCheckIcon : itemKindIcon(kind);
	return (
		<TableRow>
			<TableHead
				scope="row"
				className="sticky left-0 z-1 min-w-36 bg-card py-2 whitespace-normal max-sm:max-w-36 sm:min-w-56"
			>
				<div className="flex items-start gap-2">
					{selection ? (
						<Checkbox
							aria-label={`Choose ${name}`}
							checked={selection.checked}
							onCheckedChange={(checked) => selection.onChange(checked)}
						/>
					) : (
						<Icon aria-hidden className="mt-0.5 size-4 shrink-0 text-muted-foreground" />
					)}
					<div className="min-w-0 space-y-0.5">
						{link}
						{kind !== undefined && (
							<div className="text-xs font-normal text-muted-foreground">{itemKindLabel(kind)}</div>
						)}
						{!selection &&
							!showResults &&
							hasText(description) &&
							description.trim() !== name.trim() && (
								<p className="font-normal text-muted-foreground">{description}</p>
							)}
						{metadata}
					</div>
				</div>
			</TableHead>
			{selection ? (
				<>
					<TableCell className="text-xs text-muted-foreground">{sending}</TableCell>
					<TableCell className="text-xs text-muted-foreground">{version}</TableCell>
				</>
			) : (
				<>
					<TableCell className="text-xs text-muted-foreground">
						{split &&
							(split.people === null || split.people === 0 ? (
								splitTotalText(split)
							) : (
								<WorkspaceSplitBar split={split} yourStanding={yourStanding} quiet={quietSplit} />
							))}
					</TableCell>
					{showResults &&
						(outcomes ? <PracticeResultCells {...outcomes} /> : <TableCell colSpan={6} />)}
				</>
			)}
			<TableCell>
				<div className="flex flex-wrap items-center justify-end gap-2">
					{state}
					{actions}
				</div>
			</TableCell>
		</TableRow>
	);
}
