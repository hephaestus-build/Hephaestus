import { EmptyState } from "@/components/patterns/status/EmptyState";
import { andList } from "@/lib/text";

export interface NoWorkProps {
	/** What an empty list says when its tools are read in full. */
	title: string;
	/** The names of the tools of the list whose first import still runs, as they call themselves. */
	importing?: readonly string[];
}

const importingText = (tools: readonly string[]) =>
	`${andList.format(tools)} ${tools.length === 1 ? "is" : "are"} still importing, so work can be missing.`;

/** An empty list of work. While a tool of the list imports, an empty list is no claim that there is no work. */
export function NoWork({ title, importing }: NoWorkProps) {
	return importing === undefined || importing.length === 0 ? (
		<EmptyState variant="plain" title={title} />
	) : (
		<EmptyState variant="plain" title="No work yet" description={importingText(importing)} />
	);
}

/** The line over a list that has work already, while a tool of it still imports the rest. */
export function StillImporting({ importing }: Pick<NoWorkProps, "importing">) {
	return (
		importing !== undefined &&
		importing.length > 0 && (
			<p className="text-sm text-muted-foreground">{importingText(importing)}</p>
		)
	);
}
