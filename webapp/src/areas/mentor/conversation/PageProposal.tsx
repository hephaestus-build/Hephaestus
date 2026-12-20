import { CircleAlertIcon, CircleCheckIcon, PenLineIcon, Undo2Icon } from "lucide-react";
import type { ReactNode } from "react";

import { Button } from "@/components/ui/button";

/** One value that the proposal put on a control, as the person reads it. */
export interface ProposedControlValue {
	/** The page tools' ref of the control, unique on the page. */
	ref: string;
	/** The control's name, as the page shows it. */
	control: string;
	/** The value in words, such as "On" for a switch. */
	value: string;
}

/**
 * Where the proposal is: Hephaestus fills in the page, the values are on it, the person reverted or
 * saved them, the save failed, or the person had left the page before the proposal came.
 */
export type PageProposalState =
	| { status: "pending" }
	| { status: "applied"; onRevert: () => void; reverting?: boolean }
	| { status: "reverted" }
	| { status: "saved" }
	| { status: "save-failed"; onRevert: () => void; reverting?: boolean }
	/** `pageLink` goes back to the page, where the person can ask again. */
	| { status: "moved-on"; pageLink: ReactNode };

export interface PageProposalProps {
	/** The page that the question carried, by its title. */
	pageName: string;
	values: readonly ProposedControlValue[];
	/**
	 * The control that saves the values, which only the person presses, with the sentence of its
	 * `data-agent-confirm` mark. Absent when the values need no save, such as an open section.
	 */
	save?: { label: string; confirm: string };
	state: PageProposalState;
}

function statusLine(pageName: string, state: PageProposalState): string {
	switch (state.status) {
		case "pending": {
			return `Filling in ${pageName}…`;
		}
		case "applied": {
			return `Filled in on ${pageName}. Nothing is saved yet.`;
		}
		case "reverted": {
			return `Put back on ${pageName}.`;
		}
		case "saved": {
			return `Saved on ${pageName}.`;
		}
		case "save-failed": {
			return `Not saved. The values are still on ${pageName}.`;
		}
		case "moved-on": {
			return `You left ${pageName} before the answer came, so nothing was filled in.`;
		}
	}
}

function StatusIcon({ state }: { state: PageProposalState }) {
	switch (state.status) {
		case "saved": {
			return <CircleCheckIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />;
		}
		case "save-failed": {
			return <CircleAlertIcon aria-hidden className="size-4 shrink-0 text-destructive" />;
		}
		case "reverted": {
			return <Undo2Icon aria-hidden className="size-4 shrink-0 text-muted-foreground" />;
		}
		case "pending":
		case "applied":
		case "moved-on": {
			return <PenLineIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />;
		}
	}
}

/**
 * A page proposal in Hephaestus's answer (ADR 0170 decisions 5 and 8): the values it put on the
 * real controls of the page, the control that saves them, which only the person presses, and
 * **Revert**. It has no button that saves or confirms: the person presses the control on the page.
 */
export function PageProposal({ pageName, values, save, state }: PageProposalProps) {
	const showsValues = state.status !== "pending" && state.status !== "moved-on";
	const canRevert = state.status === "applied" || state.status === "save-failed";
	return (
		<section
			aria-label="Page proposal"
			data-slot="page-proposal"
			className="flex flex-col gap-3 rounded-lg border p-3 text-sm"
		>
			<p role="status" className="flex items-start gap-2 font-medium">
				<StatusIcon state={state} />
				<span className="min-w-0">{statusLine(pageName, state)}</span>
			</p>
			{showsValues && values.length > 0 && (
				<dl
					aria-label="Values on the page"
					className="grid grid-cols-[minmax(0,auto)_minmax(0,1fr)] gap-x-3 gap-y-1"
				>
					{values.map((each) => (
						<div key={each.ref} className="col-span-2 grid grid-cols-subgrid">
							<dt className="text-muted-foreground">{each.control}</dt>
							<dd
								className={
									state.status === "reverted" ? "wrap-break-word line-through" : "wrap-break-word"
								}
							>
								{each.value}
							</dd>
						</div>
					))}
				</dl>
			)}
			{canRevert && save !== undefined && (
				<p>
					Press <strong>{save.label}</strong> yourself. {save.confirm}
				</p>
			)}
			{state.status === "moved-on" && <p>{state.pageLink}</p>}
			{canRevert && (
				<div>
					<Button
						variant="outline"
						size="sm"
						pending={state.reverting === true}
						onClick={state.onRevert}
					>
						{state.reverting === true ? "Reverting…" : "Revert"}
					</Button>
				</div>
			)}
		</section>
	);
}
