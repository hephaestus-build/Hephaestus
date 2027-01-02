import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { questionText, type readCoverage } from "@/modules/evaluation/traces/run-evidence";

export interface RunEvidenceProps {
	/** Absent when the record of reads is not kept, or cannot be read. */
	coverage: ReturnType<typeof readCoverage>;
}

function matchCount(matches: number) {
	return matches === 1 ? "1 match" : `${matches} matches`;
}

/** What one check read of the work, and each read and search that it asked for. */
export function RunEvidence({ coverage }: RunEvidenceProps) {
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
	return (
		<div className="space-y-4 text-sm wrap-anywhere" data-agent-hidden="">
			{reads && receipts ? (
				<>
					<Collapsible defaultOpen>
						<CollapsibleSummary>
							Read changes · {reads.length === 1 ? "1 passage" : `${reads.length} passages`}
						</CollapsibleSummary>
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
											{receipt.status === "complete" ? matchCount(receipt.matches) : receipt.status}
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
		</div>
	);
}
