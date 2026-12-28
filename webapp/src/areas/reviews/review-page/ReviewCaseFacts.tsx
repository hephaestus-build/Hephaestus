import type { ReviewCaseContext } from "./review-case-model";

export function ReviewCaseFacts({
	context,
	reads,
	failedReads,
}: {
	context: ReviewCaseContext | undefined;
	reads?: number;
	failedReads?: number;
}) {
	const factsRead = context?.facts;
	const reported = factsRead?.read ?? [];
	const agents = factsRead?.agents;
	const facts = [
		...reported.map(({ source, read, of }) => `Read ${read} of ${of} ${source}`),
		agents === undefined || agents.failed === 0
			? undefined
			: `${agents.failed} of ${agents.asked} agents failed`,
		reads === undefined || reported.length > 0 ? undefined : `${reads} source reads recorded`,
		failedReads === undefined || failedReads === 0
			? undefined
			: `${failedReads} source reads failed`,
		...(factsRead?.notCaptured ?? []),
	].filter((fact) => fact !== undefined);
	return facts.length === 0 ? null : (
		<ul
			aria-label="What the review read"
			className="space-y-1 rounded-md border bg-muted/30 p-3 text-muted-foreground"
		>
			{facts.map((fact) => (
				<li key={fact}>{fact}</li>
			))}
		</ul>
	);
}
