import type { DisconnectEffects } from "@/api/types.gen";
import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";

import { type DisconnectTool, disconnectWords, stopsWords, TOOL_WORDS } from "./disconnect-words";

export interface DisconnectDialogProps {
	/** The connection as the admin saw it when the dialog opened. `null` closes the dialog. */
	target: DisconnectTarget | null;
	tool: DisconnectTool;
	/** The provider ended the connection already, so this only erases the data that still waits for its date. */
	ended?: boolean;
	/** What the server says that this disconnect does. Absent when the server gave no list. */
	effects: DisconnectEffects | undefined;
	/** Starts the disconnect. The dialog closes at once, and the caller shows the pending state and the outcome. */
	onConfirm: (target: DisconnectTarget) => void;
	onClose: () => void;
}

/**
 * Says what a disconnect erases, what it leaves to do at the provider and what stays, before an admin confirms it.
 * The lists come from the server, next to the code that erases.
 */
export function DisconnectDialog({
	target,
	tool,
	ended = false,
	effects,
	onConfirm,
	onClose,
}: DisconnectDialogProps) {
	const { name } = TOOL_WORDS[tool];
	const before = ended ? "" : `${stopsWords(tool, effects)} `;
	const erases = ended ? "This erases" : "Access ends first, then Hephaestus erases";
	return (
		<ConfirmDialog
			subject={target}
			title={() => (ended ? `Erase ${name} data now?` : `Disconnect ${name}?`)}
			description={
				effects === undefined
					? `${before}This erases the data that Hephaestus stored from ${name}, and you cannot undo this. We could not read the list of that data. Reload the page to see it before you ${ended ? "erase it" : "disconnect"}.`
					: `${before}${erases} the data below. You cannot undo this.`
			}
			details={() => <Effects tool={tool} ended={ended} effects={effects} />}
			confirmLabel={ended ? `Erase ${name} data` : `Disconnect ${name}`}
			onConfirm={onConfirm}
			onClose={onClose}
		/>
	);
}

function Effects({
	tool,
	ended,
	effects,
}: Pick<DisconnectDialogProps, "tool" | "ended" | "effects">) {
	const { name, again, instead } = TOOL_WORDS[tool];
	const otherWay =
		ended === true
			? `To keep the data, cancel and connect the same ${name} workspace again.`
			: instead;
	const lists = effects && disconnectWords(tool, effects);
	return (
		<div className="flex flex-col gap-3 text-sm">
			<DescriptionList variant="stacked">
				{lists && (
					<>
						<DescriptionListRow label="Erased now">
							<ul className="list-disc ps-4">
								{lists.erased.map((entry) => (
									<li key={entry}>{entry}</li>
								))}
							</ul>
						</DescriptionListRow>
						{lists.atProvider.length > 0 && (
							<DescriptionListRow label={`Remaining steps in ${name}`}>
								{lists.atProvider.map((step) => (
									<p key={step}>{step}</p>
								))}
							</DescriptionListRow>
						)}
						<DescriptionListRow label="Stays">{lists.kept}</DescriptionListRow>
					</>
				)}
				<DescriptionListRow label={`If you connect ${name} again`}>{again}</DescriptionListRow>
			</DescriptionList>
			{otherWay !== undefined && <p>{otherWay}</p>}
		</div>
	);
}
