import type { MyProductFeedback } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { InlineLink } from "@/components/ui/inline-link";
import { GitHubReference } from "@/integrations/github/components/Reference";
import { hasText } from "@/lib/text";

import { closedAs } from "./sharing-copy";

export interface ReportStatusLineProps {
	report: Pick<
		MyProductFeedback,
		"createdAt" | "state" | "route" | "issueUrl" | "issueNumber" | "issueClosedAs"
	>;
}

/**
 * What happened to a report, in the order it happened: sent, filed, closed. It names only what the
 * server records, so a step without a time carries none. A filed issue that the reader may open is
 * a link.
 */
export function ReportStatusLine({ report }: ReportStatusLineProps) {
	const filed = report.state === "FILED";
	const visibility = report.route === "PUBLIC" ? "public" : "private";
	const issue =
		report.issueNumber === undefined ? (
			`a ${visibility} issue`
		) : (
			<>
				{visibility} issue{" "}
				<GitHubReference
					place={{ kind: "number", number: report.issueNumber }}
					register="compact"
				/>
			</>
		);
	return (
		<p className="text-sm text-muted-foreground">
			Sent <RelativeTime value={report.createdAt} />
			{filed && (
				<>
					{" · Filed as "}
					{hasText(report.issueUrl) ? (
						<InlineLink href={report.issueUrl} external tone="prose">
							{issue}
						</InlineLink>
					) : (
						issue
					)}
				</>
			)}
			{filed && hasText(report.issueClosedAs) && ` · Closed as ${closedAs(report.issueClosedAs)}`}
		</p>
	);
}
