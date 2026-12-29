/** The date of a text. In its own file, so that About does not load the renderer of the operator's texts. */
export function LastUpdated({ children }: { children: string }) {
	return <p className="text-sm text-muted-foreground">Last updated: {children}</p>;
}
