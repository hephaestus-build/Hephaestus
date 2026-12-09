import type { ReviewFeedback } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { UNTRUSTED_MARKDOWN_PROSE, LazyMarkdown } from "@/components/common/UntrustedMarkdown";
import { WrittenByHephaestusNote } from "@/components/common/WrittenByHephaestusNote";
import { adminWithheldText } from "@/components/practice-vocabulary/feedback-destination-defs";
import { Card, CardContent, CardHeader } from "@/components/ui/card";
import {
	CodeBlock,
	CodeBlockActions,
	CodeBlockContent,
	CodeBlockCopyButton,
} from "@/components/ui/code-block";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { lazyComponent, useLazyComponent } from "@/lib/lazy-component";
import { hasText } from "@/lib/text";

const feedbackMarkdown = lazyComponent<{ body: string }>(async () => {
	const markdown = await import("./FeedbackMarkdown");
	return markdown.FeedbackMarkdown;
});

/** Loads the feedback renderer ahead of its first use, so a body then renders in the same pass. */
export const loadFeedbackMarkdown = feedbackMarkdown.preload;

export type FeedbackBodyFeedback = Pick<ReviewFeedback, "destination" | "textHidden"> & {
	body: string | null;
};

export interface FeedbackBodyProps {
	feedback: FeedbackBodyFeedback;
	className?: string;
}

export function FeedbackBody({ feedback, className }: FeedbackBodyProps) {
	const { body } = feedback;
	const FeedbackMarkdown = useLazyComponent(feedbackMarkdown);
	const withheld = adminWithheldText(feedback.destination);

	// Private-destination text must stay hidden even if the caller supplies it.
	if (withheld) {
		return (
			<Card flush className={className}>
				<CardContent className="space-y-2 py-4">
					<p className="text-muted-foreground">{withheld.detail}</p>
				</CardContent>
			</Card>
		);
	}

	if (feedback.textHidden || !hasText(body)) {
		return (
			<Card flush className={className}>
				<CardContent className="py-4">
					<p className="text-muted-foreground">
						{feedback.textHidden
							? "Feedback text is hidden because access to its sources could not be verified."
							: "No feedback text is recorded here."}
					</p>
				</CardContent>
			</Card>
		);
	}

	return (
		<Card flush className={className}>
			<Tabs defaultValue="rendered" className="gap-0">
				<CardHeader className="flex flex-wrap items-center justify-between gap-2 pt-3 pb-2">
					<TabsList aria-label="How to show the feedback">
						<TabsTrigger value="rendered" className="px-3">
							Rendered
						</TabsTrigger>
						<TabsTrigger value="source" className="px-3">
							Source
						</TabsTrigger>
					</TabsList>
				</CardHeader>
				<CardContent className="pb-4">
					<TabsContent value="rendered" className={UNTRUSTED_MARKDOWN_PROSE}>
						<LazyMarkdown source={body}>
							<FeedbackMarkdown body={body} />
						</LazyMarkdown>
					</TabsContent>
					<TabsContent value="source">
						<CodeBlock size="sm">
							<CodeBlockActions>
								<CodeBlockCopyButton value={body} aria-label="Copy source" />
							</CodeBlockActions>
							{/* One text node, so the source is the stored text exactly. */}
							<CodeBlockContent wrap>{body}</CodeBlockContent>
						</CodeBlock>
					</TabsContent>
					<WrittenByHephaestusNote className="mt-3" />
				</CardContent>
			</Tabs>
		</Card>
	);
}
