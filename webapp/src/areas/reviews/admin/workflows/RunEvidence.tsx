import type { ReviewResultDetail } from "@/api/types.gen";
import { ResultEvidence } from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { questionText, type readCoverage } from "./run-evidence";

export interface RunEvidenceProps {
	name: string;
	coverage: ReturnType<typeof readCoverage>;
	result?: Pick<ReviewResultDetail, "summary" | "evidence" | "evidenceHidden" | "problems">;
	reason?: string;
}
export function RunEvidence({ name, coverage, result, reason }: RunEvidenceProps) {
	const reads = coverage && [
		...new Map(
			coverage.flatMap((group) => group.read).map((read) => [JSON.stringify(read), read]),
		).values(),
	];
	const receipts = coverage && [
		...new Map(
			coverage.flatMap((group) => group.receipts).map((receipt) => [receipt.id, receipt]),
		).values(),
	];
	const citations = result?.evidence?.citations ?? [];
	return (
		<div className="space-y-4 wrap-anywhere" data-agent-hidden="">
			<h2 className="text-lg font-semibold">{name}</h2>
			{reason !== undefined && <p>{reason}</p>}
			{reads && receipts ? (
				<>
					<Collapsible defaultOpen>
						<CollapsibleSummary>Read changes · {reads.length} passages</CollapsibleSummary>
						<CollapsibleContent>
							<ul className="divide-y">
								{reads.map((read) => (
									<li className="py-2" key={JSON.stringify(read)}>
										<code>{read.source}</code>
										<p>
											Lines {read.from}–{read.to} · {read.revision}
										</p>
									</li>
								))}
							</ul>
						</CollapsibleContent>
					</Collapsible>
					{receipts.length > 0 && (
						<Collapsible defaultOpen>
							<CollapsibleSummary>Reads and searches</CollapsibleSummary>
							<CollapsibleContent>
								<ul>
									{receipts.map((receipt) => (
										<li key={receipt.id} className="py-1">
											{questionText(receipt.query)} ·{" "}
											{receipt.status === "complete"
												? `${receipt.matches} matches`
												: receipt.status}
										</li>
									))}
								</ul>
							</CollapsibleContent>
						</Collapsible>
					)}
				</>
			) : (
				<p>The record of reads is unavailable.</p>
			)}
			{result && (
				<section className="space-y-2">
					<h3 className="font-semibold">Answer</h3>
					<p>{result.summary}</p>
					<ResultEvidence
						citations={[...citations, ...result.problems.flatMap((problem) => problem.citations)]}
						hidden={result.evidenceHidden}
					/>
				</section>
			)}
		</div>
	);
}
