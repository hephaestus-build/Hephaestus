export interface ExpiredDetailsNoteProps {
	/** Whether tables with the calls that remain stand below the note. */
	hasTables: boolean;
}

/** Why the month's spend is higher than the calls that the page can still list. Both consoles render it. */
export function ExpiredDetailsNote({ hasTables }: ExpiredDetailsNoteProps) {
	return (
		<p className="text-sm text-muted-foreground">
			Calls still count toward this month’s spend after their details expire.
			{hasTables && " The tables include only calls with saved details."}
		</p>
	);
}
