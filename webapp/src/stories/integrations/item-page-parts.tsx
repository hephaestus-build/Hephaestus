export function itemPageParts(name: string) {
	return {
		review: (
			<section aria-label="Review" className="rounded-lg border p-4 text-sm">
				<h2 className="font-medium">Review</h2>
				<p className="text-muted-foreground">1 observation on this {name}</p>
			</section>
		),
		history: (
			<section aria-label="History" className="text-sm">
				<h2 className="font-medium">History</h2>
				<p className="text-muted-foreground">3 events</p>
			</section>
		),
		links: (
			<section aria-label="Linked work" className="text-sm">
				<h2 className="font-medium">Linked work</h2>
				<p className="text-muted-foreground">Closes #412</p>
			</section>
		),
		partLink: (anchor: string) => <a href={`#${encodeURIComponent(anchor)}`} />,
	};
}
