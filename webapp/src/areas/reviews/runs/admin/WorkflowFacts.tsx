import type { Facts } from "@/api/types.gen";
import { evidenceSourceDef } from "@/components/practice-vocabulary/evidence-source-defs";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { formatNumber } from "@/lib/numbers";

function unitFor(source: string) {
	if (evidenceSourceDef(source).locator === "code") {
		return "file";
	}
	switch (source) {
		case "slack.conversation.thread": {
			return "message";
		}
		case "docs.document.core": {
			return "section";
		}
		case "team.work.elements":
		case "design.work.elements": {
			return "element";
		}
		case "scm.pull-request.comments":
		case "scm.issue.comments":
		case "docs.document.comments":
		case "scm.general-review-comments": {
			return "comment";
		}
		default: {
			return "item";
		}
	}
}

export function WorkflowFacts({ facts }: { facts: Facts }) {
	const { agents, notCaptured = [] } = facts;
	const { asked, failed } = agents ?? {};
	const readings = (facts.read ?? []).flatMap(({ source, of, read, missed }) =>
		source !== undefined && of !== undefined && of > 0 && read !== undefined
			? [{ source, of, read, missed }]
			: [],
	);
	if (
		readings.length === 0 &&
		(failed === undefined || failed === 0 || asked === undefined) &&
		notCaptured.length === 0
	) {
		return null;
	}
	return (
		<ul className="space-y-1 text-sm wrap-anywhere text-muted-foreground">
			{readings.map(({ source, read, of, missed }) => {
				const summary = `Read ${formatNumber(read)} of ${formatNumber(of)} ${unitFor(source)}${of === 1 ? "" : "s"}`;
				return (
					<li key={source}>
						{missed && missed.length > 0 ? (
							<Collapsible>
								<CollapsibleSummary>{summary}</CollapsibleSummary>
								<CollapsibleContent>
									<p>Not read</p>
									<ul>
										{missed.map((name) => (
											<li key={name}>{name}</li>
										))}
									</ul>
								</CollapsibleContent>
							</Collapsible>
						) : (
							summary
						)}
					</li>
				);
			})}
			{asked !== undefined && failed !== undefined && failed > 0 && (
				<li>
					{formatNumber(failed)} of {formatNumber(asked)} {asked === 1 ? "agent" : "agents"} failed
				</li>
			)}
			{notCaptured.map((item, index) => (
				<li key={`${item}:${index}`}>{captureMessage(item)}</li>
			))}
		</ul>
	);
}

function captureMessage(item: string) {
	if (!/^\d+ /u.test(item)) {
		return `Not captured: ${item}`;
	}
	return `${item} ${item.startsWith("1 ") ? "was" : "were"} not captured`;
}
