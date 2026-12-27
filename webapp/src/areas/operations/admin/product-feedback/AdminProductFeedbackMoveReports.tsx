import { useState } from "react";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { Button } from "@/components/ui/button";

export interface AdminProductFeedbackMoveReportsProps {
	/** Saved reports that the private repository can take now. */
	count: number;
	reportIds: string[];
	moving: boolean;
	onMove: (reportIds: string[]) => void;
}

function reports(count: number): string {
	return count === 1 ? "1 report" : `${count} reports`;
}

/** Offers what waits for the admins to the repository that can now take it. Renders nothing otherwise. */
export function AdminProductFeedbackMoveReports({
	count,
	reportIds,
	moving,
	onMove,
}: AdminProductFeedbackMoveReportsProps) {
	const [selection, setSelection] = useState<string[] | null>(null);
	if (reportIds.length === 0 && selection === null) {
		return null;
	}
	return (
		<div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-border p-3">
			<p className="text-sm">{reports(count)} can move to the private repository.</p>
			<Button pending={moving} type="button" size="sm" onClick={() => setSelection(reportIds)}>
				{moving ? "Moving…" : "Move to GitHub"}
			</Button>
			<ConfirmDialog
				subject={selection}
				title={(ids) => `Move ${reports(ids.length)} to GitHub?`}
				description="Each one becomes a private issue, so its text leaves this instance and the sender’s name stays here. An AI model drafts the newer ones. Older reports go as written, and no AI model reads them. You cannot take this back."
				confirmLabel="Move to GitHub"
				confirmVariant="default"
				onConfirm={onMove}
				onClose={() => setSelection(null)}
			/>
		</div>
	);
}
