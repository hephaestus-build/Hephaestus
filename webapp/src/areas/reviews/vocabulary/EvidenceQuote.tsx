import { CopyButton } from "@/components/ui/copy-button";

/** A message or a document passage. Its source is named by the enclosing figure or section. */
export function EvidenceQuote({ quote }: { quote: string }) {
	return (
		<div className="flex min-w-0 items-start gap-2 border-s-2 ps-3">
			{/* A quote can contain a person's message or a token. The page tools can see the action only. */}
			<blockquote
				dir="auto"
				data-agent-hidden
				className="min-w-0 flex-1 text-sm wrap-anywhere whitespace-pre-wrap"
			>
				{quote}
			</blockquote>
			<CopyButton value={quote} aria-label="Copy passage" />
		</div>
	);
}
