import { evidenceSourceDef } from "@/components/practice-vocabulary/evidence-source-defs";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { formatNumber } from "@/lib/numbers";
import type { Facts } from "./review-call-types";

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
		case "scm.general-review-comments": {
			return "comment";
		}
		default: {
			return "item";
		}
	}
}

export function WorkflowFacts({ facts }: { facts: Facts }) {
	const { agents, notCaptured } = facts;
	const readings = facts.read.filter((entry) => entry.of > 0);
	if (readings.length === 0 && !agents.failed && notCaptured.length === 0) {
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
			{agents.failed > 0 && (
				<li>
					{formatNumber(agents.failed)} of {formatNumber(agents.asked)}{" "}
					{agents.asked === 1 ? "agent" : "agents"} failed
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
