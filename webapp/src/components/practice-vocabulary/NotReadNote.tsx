export interface NotReadNoteProps {
	/** The server's sentence, or null when Hephaestus knows of nothing that it left out. */
	notRead: string | null;
}

/** What Hephaestus did not read of the work and of the other sources that an observation names. The server words it, never the model. */
export function NotReadNote({ notRead }: NotReadNoteProps) {
	return notRead === null ? null : <p className="text-sm text-muted-foreground">{notRead}</p>;
}
