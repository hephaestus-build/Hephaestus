import type { DisconnectEffects } from "@/api/types.gen";
import type { DisconnectTarget } from "@/areas/context/connections/lib/disconnect-target";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { ItemReference } from "@/domain/items/ItemReference";

import {
	type DisconnectedConnection,
	type DisconnectWords,
	disconnectSettings,
} from "@/areas/context/connections/lib/settings";
import { disconnectWords, stopsWords } from "./disconnect-words";

export interface DisconnectDialogProps extends DisconnectedConnection {
	/** The connection as the admin saw it when the dialog opened. `null` closes the dialog. */
	target: DisconnectTarget | null;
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
	kind,
	managedAtProvider,
	ended = false,
	effects,
	onConfirm,
	onClose,
}: DisconnectDialogProps) {
	const settings = disconnectSettings({ kind, managedAtProvider });
	const { name } = settings;
	const before = ended ? "" : `${stopsWords(settings, effects)} `;
	const erases = ended ? "This erases" : "Access ends first, then Hephaestus erases";
	return (
		<ConfirmDialog
			subject={target}
			title={() => (ended ? `Erase ${name} data now?` : `Disconnect ${name}?`)}
			description={
				effects === undefined
					? `${before}This permanently erases the data Hephaestus stored from ${name}. You cannot undo this. The list of affected data is unavailable. Reload the page to review the list before you ${ended ? "erase the data" : "disconnect"}.`
					: `${before}${erases} the data below. You cannot undo this.`
			}
			details={(subject) => (
				<div className="space-y-3">
					<ItemReference to={subject.reference} level="placed" interactive={false} />
					<Effects settings={settings} ended={ended} effects={effects} />
				</div>
			)}
			confirmLabel={ended ? `Erase ${name} data` : `Disconnect ${name}`}
			onConfirm={onConfirm}
			onClose={onClose}
		/>
	);
}

function Effects({
	settings,
	ended,
	effects,
}: Pick<DisconnectDialogProps, "ended" | "effects"> & { settings: DisconnectWords }) {
	const { name, again, instead } = settings;
	const otherWay =
		ended === true
			? `To keep the data, cancel and connect the same ${name} workspace again.`
			: instead;
	const lists = effects && disconnectWords(settings, effects);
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
							<DescriptionListRow label={`Still to do in ${name}`}>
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
