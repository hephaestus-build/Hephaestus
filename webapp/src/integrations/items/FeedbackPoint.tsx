import { ArrowRight } from "lucide-react";
import type { ReactNode } from "react";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import type { ProviderReference } from "@/lib/item-reference";

import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";

import { hasText } from "@/lib/text";

export interface FeedbackPointData {
	kind: "IMPROVE" | "ANSWER" | "KEEP";
	seen: string;
	why: string;
	next: string | null;
	example: string | null;
	practiceNames: string[];
	places: { reference: ProviderReference; quote: string | null; feedback?: ReactNode }[];
}

export function FeedbackPoint({
	point,
	showHeadline = true,
}: {
	point: FeedbackPointData;
	showHeadline?: boolean;
}) {
	return (
		<div className="space-y-3">
			{showHeadline && <p className="font-semibold">{point.seen}</p>}
			{hasText(point.why) && (
				<div className={UNTRUSTED_MARKDOWN_PROSE}>
					<UntrustedMarkdown>{point.why}</UntrustedMarkdown>
				</div>
			)}
			{point.next !== null && (
				<div className="flex items-start gap-2 rounded-md bg-muted/50 p-3 text-base font-medium">
					<ArrowRight className="mt-1 size-4 shrink-0" aria-hidden />
					<div className={UNTRUSTED_MARKDOWN_PROSE}>
						<UntrustedMarkdown>{point.next}</UntrustedMarkdown>
					</div>
				</div>
			)}
			{point.example !== null && (
				<pre className="overflow-auto rounded-md bg-muted p-3 text-xs">
					<code>{point.example}</code>
				</pre>
			)}
			{point.places.length > 0 && (
				<ItemScope items={point.places.map(({ reference }) => reference)}>
					<ul aria-label="Work referenced" className="divide-y rounded-md border">
						{point.places.map(({ reference, quote, feedback }, index) => (
							<li key={index} className="space-y-1 px-3 py-2">
								<ItemReference to={reference} level="placed" />
								{feedback}
								{quote !== null && (
									<blockquote data-agent-hidden className="text-muted-foreground">
										{quote}
									</blockquote>
								)}
							</li>
						))}
					</ul>
				</ItemScope>
			)}
			{showHeadline && point.practiceNames.length > 0 && (
				<p className="text-xs text-muted-foreground">{point.practiceNames.join(" · ")}</p>
			)}
		</div>
	);
}
