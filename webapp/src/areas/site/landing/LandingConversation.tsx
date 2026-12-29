import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { Badge } from "@/components/ui/badge";
import { Bubble, BubbleContent } from "@/components/ui/bubble";
import {
	Message,
	MessageAvatar,
	MessageContent,
	MessageGroup,
	MessageHeader,
} from "@/components/ui/message";

/** A short exchange that shows what a mentor does: it remembers, asks, and leaves the decision to you. */
export function LandingConversation() {
	return (
		<figure className="mx-auto w-full max-w-lg rounded-2xl border bg-card p-5 shadow-sm sm:p-7">
			<figcaption className="mb-6 text-sm text-muted-foreground">Example conversation</figcaption>
			<MessageGroup>
				<OwnMessage>I’ve sketched two ideas. I can’t decide which one to show the team.</OwnMessage>
				<Message>
					<MessageAvatar aria-hidden>
						<HephaestusMark size={24} />
					</MessageAvatar>
					<MessageHeader>
						Hephaestus <Badge variant="muted">AI</Badge>
					</MessageHeader>
					<MessageContent>
						<Bubble variant="ghost">
							<BubbleContent render={<p />}>
								You said you wanted feedback earlier this time. What could you ask the team before
								you choose?
							</BubbleContent>
						</Bubble>
					</MessageContent>
				</Message>
				<OwnMessage>I could show them both and ask, “Where would you get stuck?”</OwnMessage>
			</MessageGroup>
		</figure>
	);
}

function OwnMessage({ children }: { children: string }) {
	return (
		<Message align="end">
			<MessageContent>
				<Bubble variant="muted" align="end">
					<BubbleContent render={<p />}>
						<span className="sr-only">You: </span>
						{children}
					</BubbleContent>
				</Bubble>
			</MessageContent>
		</Message>
	);
}
