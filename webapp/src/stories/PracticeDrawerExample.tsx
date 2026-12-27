import { BookOpenIcon, ChevronRightIcon, GitPullRequestIcon } from "lucide-react";
import { useState } from "react";
import {
	DetailDrawerHeader,
	LevelPathRow,
} from "@/components/layout/detail-drawer/DetailDrawerHeader";
import { DetailDrawerStack } from "@/components/layout/detail-drawer/DetailDrawerStack";
import { levelPathAt } from "@/components/layout/detail-drawer/level-path";
import { Button } from "@/components/ui/button";
import { DrawerBody, DrawerDescription, DrawerTitle } from "@/components/ui/drawer";

const levels = [
	{
		kind: "Group",
		id: "review-ready",
		title: "Review-ready changes",
		description: "Make it easier for a reviewer to understand a change.",
	},
	{
		kind: "Practice",
		id: "explain-why",
		title: "Explain why the change is needed",
		description: "Describe the problem and how the change solves it.",
		icon: BookOpenIcon,
	},
	{
		kind: "Pull request",
		id: "128",
		title: "Keep the draft after sign-in",
		description: "Pull request #128 in hephaestus/web",
		icon: GitPullRequestIcon,
	},
];

/** The Practice profile's stack, with the open path held locally for Storybook. */
export function PracticeDrawerExample() {
	const [count, setCount] = useState(0);
	const stack = levels.slice(0, count);
	const pathAt = levelPathAt(stack, {
		pageLabel: "Practice profile",
		labelOf: (entry) => entry.title,
	});
	return (
		<>
			<Button size="sm" variant="outline" onClick={() => setCount(1)}>
				<BookOpenIcon aria-hidden />
				Practice profile
			</Button>
			<DetailDrawerStack stack={stack} onClose={setCount}>
				{(entry, drawer) => {
					const { nested, depth } = drawer;
					const level = levels[depth];
					if (!level) {
						return null;
					}
					const next = levels[depth + 1];
					return (
						<>
							<DetailDrawerHeader nested={nested} dismiss="inPath">
								<div className="min-w-0 flex-1 space-y-2">
									<LevelPathRow {...pathAt(drawer)} current={entry.kind} />
									<DrawerTitle size="lg">{level.title}</DrawerTitle>
									<DrawerDescription>{level.description}</DrawerDescription>
								</div>
							</DetailDrawerHeader>
							<DrawerBody>
								{next ? (
									<div className="space-y-2">
										<h3 className="font-medium">
											{nested ? "Example from your work" : "Practice"}
										</h3>
										<Button
											variant="outline"
											className="w-full justify-start text-start"
											onClick={() => setCount(depth + 2)}
										>
											{next.icon && <next.icon aria-hidden className="text-highlight" />}
											{next.title}
											<ChevronRightIcon
												aria-hidden
												className="ms-auto text-muted-foreground rtl:rotate-180"
											/>
										</Button>
									</div>
								) : (
									<div className="max-w-prose space-y-6 leading-relaxed">
										<section className="space-y-2">
											<h3 className="font-medium">From the description</h3>
											<blockquote className="rounded-lg bg-muted p-4">
												When a session expires, signing in clears the review comment. Save the draft
												before redirecting and restore it when the reviewer returns.
											</blockquote>
										</section>
										<section className="space-y-2">
											<h3 className="font-medium">What worked</h3>
											<p>
												Opening with the lost comment explains why the change matters. A reviewer
												can use that first sentence to test the fix.
											</p>
										</section>
									</div>
								)}
							</DrawerBody>
						</>
					);
				}}
			</DetailDrawerStack>
		</>
	);
}
