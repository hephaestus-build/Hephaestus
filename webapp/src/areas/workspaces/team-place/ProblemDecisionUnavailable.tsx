/**
 * Stands where a problem's decision action would be when the server will not show the problem's decisions, for example
 * after the member lost access to it. It offers no way to record, because the form could not name what it replaces.
 */
export function ProblemDecisionUnavailable() {
	return (
		<p className="text-sm text-muted-foreground">
			Hephaestus cannot show decisions for this problem.
		</p>
	);
}
