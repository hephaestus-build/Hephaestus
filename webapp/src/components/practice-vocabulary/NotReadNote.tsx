export interface NotReadNoteProps {
	/** The server's sentence, or null when Hephaestus knows of nothing that it left out. */
	notRead: string | null;
}

/**
 * One line beside a Check that says what Hephaestus did not read.
 *
 * **Use it** wherever a Check is shown in full: on the practice profile, in practice reviews and in a trial.
 * **Not for** a Check that could not be made at all: that is its outcome, Could not determine.
 *
 * The server words the sentence, never the model. With nothing left out, it renders nothing.
 */
export function NotReadNote({ notRead }: NotReadNoteProps) {
	return notRead === null ? null : <p className="text-sm text-muted-foreground">{notRead}</p>;
}
