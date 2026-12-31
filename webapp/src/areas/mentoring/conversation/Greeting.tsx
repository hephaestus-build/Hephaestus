import type { WorkNoun } from "@/api/types.gen";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { Button } from "@/components/ui/button";
import { article } from "@/integrations/items/sentence";
import { workNames } from "@/lib/item-kinds";
import { useWorkOptions } from "@/lib/work-options";

export interface GreetingProps {
	/**
	 * Puts an example question into the composer, so the developer sees what they can ask. It never
	 * sends. Absent where no example applies.
	 */
	onAsk?: (question: string) => void;
}

/**
 * Questions that the workspace's practice catalog answers before any review of the developer's work:
 * an example never presumes feedback that may not exist yet. None asks how a review works: no
 * document that the conversation reads describes it.
 */
function exampleQuestions(work: WorkNoun): string[] {
	return [
		"Which practices apply in this workspace?",
		`What does ${article(work)} that meets this workspace’s practices look like?`,
		"Why do this workspace’s practices matter?",
	];
}

/**
 * Hephaestus's welcome on a conversation that has not started. The AI disclosure under the
 * conversation stays after the first message, so the welcome does not repeat it.
 */
export function Greeting({ onAsk }: GreetingProps) {
	const options = useWorkOptions();
	const work = workNames(options.map(({ kind, name }) => ({ key: kind, name })));
	return (
		<div className="mx-auto flex size-full max-w-3xl flex-col justify-center px-4 motion-safe:transition-[opacity,translate] motion-safe:duration-300 motion-safe:ease-enter sm:px-8 md:mt-20 motion-safe:starting:translate-y-2 motion-safe:starting:opacity-0">
			<div className="mb-4 flex flex-col items-start gap-4 sm:flex-row">
				<HephaestusMark size={64} />
				<div className="flex min-w-0 flex-col gap-2">
					<p className="text-2xl type-display">Ask Hephaestus about your work</p>
					<p className="max-w-prose text-sm text-muted-foreground">
						Ask why you got feedback, what a practice means, or what to try next.
					</p>
					{onAsk !== undefined && (
						<ul aria-label="Example questions" className="mt-2 flex flex-col items-start gap-2">
							{exampleQuestions(work).map((question) => (
								<li key={question}>
									<Button
										type="button"
										variant="outline"
										size="sm"
										className="h-auto text-left whitespace-normal"
										onClick={() => onAsk(question)}
									>
										{question}
									</Button>
								</li>
							))}
						</ul>
					)}
				</div>
			</div>
		</div>
	);
}
