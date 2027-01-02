import {
	UNTRUSTED_MARKDOWN_PROSE,
	LazyMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { Card, CardContent, CardHeader } from "@/components/ui/card";
import { CodeBlock, CodeBlockActions, CodeBlockContent } from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { WrittenByHephaestusNote } from "@/domain/learning/WrittenByHephaestusNote";
import { lazyComponent, useLazyComponent } from "@/lib/lazy-component";
import { hasText } from "@/lib/text";

const feedbackMarkdown = lazyComponent<{ body: string }>(async () => {
	const markdown = await import("./FeedbackMarkdown");
	return markdown.FeedbackMarkdown;
});

/** Loads the feedback renderer ahead of its first use, so a body then renders in the same pass. */
export const loadFeedbackMarkdown = feedbackMarkdown.preload;

export interface FeedbackBodyProps {
	/** The text on the work now. Null while its tool does not give it. */
	body: string | null;
	className?: string;
}

export function FeedbackBody({ body, className }: FeedbackBodyProps) {
	const FeedbackMarkdown = useLazyComponent(feedbackMarkdown);

	if (!hasText(body)) {
		return (
			<Card flush className={className}>
				<CardContent className="py-4">
					<p className="text-muted-foreground">
						Hephaestus could not read the text of this comment for you.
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
								<CopyButton value={body} aria-label="Copy source" />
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
