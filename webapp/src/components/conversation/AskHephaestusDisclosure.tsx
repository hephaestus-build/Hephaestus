import { cn } from "cn";

export interface AskHephaestusDisclosureProps {
	/** Lets the composer name this line as its description, so a screen reader reads it on focus. */
	id?: string;
	/**
	 * The workspace that uses Hephaestus here, with its name once it is read; absent in the person's
	 * own place, which no workspace uses.
	 */
	workspace?: { name?: string };
	className?: string;
}

/**
 * Says, for as long as the conversation shows, that the reader talks with an AI system (EU AI Act
 * Art. 50(1); 50(5) asks for it clearly, at the first interaction at the latest, and accessibly). It
 * also names the workspace that uses Hephaestus, so the reader knows which workspace's work it
 * answers about; the person's own place names none. The "AI" badges beside Hephaestus's name are a visual cue, not this disclosure.
 */
export function AskHephaestusDisclosure({
	id,
	workspace,
	className,
}: AskHephaestusDisclosureProps) {
	let user = "";
	if (workspace !== undefined) {
		user =
			workspace.name === undefined
				? " that this workspace uses"
				: ` that the ${workspace.name} workspace uses`;
	}
	return (
		<p id={id} className={cn("text-center text-xs text-balance text-muted-foreground", className)}>
			Hephaestus is an AI system{user}. Its answers can be wrong, so check anything important before
			you rely on it.
		</p>
	);
}
